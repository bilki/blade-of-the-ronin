package ronin.server

import java.io.ByteArrayOutputStream
import java.security.spec.ECGenParameterSpec
import java.security.{KeyPairGenerator, MessageDigest, SecureRandom, Signature}
import java.security.interfaces.{ECPrivateKey, ECPublicKey}
import java.util.Base64

/** A passkey in software, for tests: makes the answers a browser would give to a WebAuthn ceremony (attestation "none",
  * ES256, user verified), so the real library can be checked without a browser.
  */
final class SoftAuthenticator(rpId: String, origin: String):
  private val random = new SecureRandom()
  private val keys = { val g = KeyPairGenerator.getInstance("EC"); g.initialize(new ECGenParameterSpec("secp256r1")); g.generateKeyPair() }
  val credentialId: Array[Byte] = { val b = new Array[Byte](32); random.nextBytes(b); b }
  private var counter: Int = 0
  private var userHandle: Array[Byte] = Array.emptyByteArray

  private def b64(bytes: Array[Byte]): String = Base64.getUrlEncoder.withoutPadding.encodeToString(bytes)
  private def unb64(s: String): Array[Byte]   = Base64.getUrlDecoder.decode(s)
  private def sha(bytes: Array[Byte]): Array[Byte] = MessageDigest.getInstance("SHA-256").digest(bytes)

  // A little CBOR: what a COSE key and an attestation object need.
  private def head(out: ByteArrayOutputStream, major: Int, n: Long): Unit =
    if n < 24 then out.write((major << 5) | n.toInt)
    else if n < 256 then { out.write((major << 5) | 24); out.write(n.toInt) }
    else { out.write((major << 5) | 25); out.write((n >> 8).toInt & 0xff); out.write(n.toInt & 0xff) }
  private def int(out: ByteArrayOutputStream, n: Long): Unit = if n >= 0 then head(out, 0, n) else head(out, 1, -1 - n)
  private def bytes(out: ByteArrayOutputStream, b: Array[Byte]): Unit = { head(out, 2, b.length); out.write(b) }
  private def text(out: ByteArrayOutputStream, s: String): Unit = { val b = s.getBytes("UTF-8"); head(out, 3, b.length); out.write(b) }

  private def fixed(n: java.math.BigInteger): Array[Byte] =
    val raw = n.toByteArray.dropWhile(_ == 0)
    Array.fill(32 - raw.length)(0.toByte) ++ raw

  private def coseKey: Array[Byte] =
    val pub = keys.getPublic.asInstanceOf[ECPublicKey]
    val o   = new ByteArrayOutputStream()
    head(o, 5, 5)
    int(o, 1); int(o, 2)
    int(o, 3); int(o, -7)
    int(o, -1); int(o, 1)
    int(o, -2); bytes(o, fixed(pub.getW.getAffineX))
    int(o, -3); bytes(o, fixed(pub.getW.getAffineY))
    o.toByteArray

  private def int32(n: Int): Array[Byte] = Array((n >>> 24).toByte, (n >>> 16).toByte, (n >>> 8).toByte, n.toByte)

  private def clientData(kind: String, challenge: String, org: String): Array[Byte] =
    ujson.write(ujson.Obj("type" -> kind, "challenge" -> challenge, "origin" -> org, "crossOrigin" -> false)).getBytes("UTF-8")

  /** The browser's answer to `navigator.credentials.create` for these options (the `publicKey` JSON). */
  def create(options: String, org: String = origin, rp: String = rpId): String =
    val v = ujson.read(options)
    userHandle = unb64(v("user")("id").str)
    val authData =
      sha(rp.getBytes("UTF-8")) ++ Array(0x45.toByte) ++ int32(counter) ++ Array.fill(16)(0.toByte) ++
        Array((credentialId.length >> 8).toByte, credentialId.length.toByte) ++ credentialId ++ coseKey
    val att = new ByteArrayOutputStream()
    head(att, 5, 3)
    text(att, "fmt"); text(att, "none")
    text(att, "attStmt"); head(att, 5, 0)
    text(att, "authData"); bytes(att, authData)
    ujson.write(ujson.Obj(
      "id" -> b64(credentialId), "rawId" -> b64(credentialId), "type" -> "public-key",
      "response" -> ujson.Obj("clientDataJSON" -> b64(clientData("webauthn.create", v("challenge").str, org)), "attestationObject" -> b64(att.toByteArray)),
      "clientExtensionResults" -> ujson.Obj()
    ))

  /** The browser's answer to `navigator.credentials.get`. `bump` is how far the signature counter moves. */
  def get(options: String, org: String = origin, rp: String = rpId, bump: Int = 1): String =
    val v = ujson.read(options)
    counter += bump
    val data     = clientData("webauthn.get", v("challenge").str, org)
    val authData = sha(rp.getBytes("UTF-8")) ++ Array(0x05.toByte) ++ int32(counter)
    val sig      = Signature.getInstance("SHA256withECDSA")
    sig.initSign(keys.getPrivate.asInstanceOf[ECPrivateKey])
    sig.update(authData ++ sha(data))
    ujson.write(ujson.Obj(
      "id" -> b64(credentialId), "rawId" -> b64(credentialId), "type" -> "public-key",
      "response" -> ujson.Obj(
        "clientDataJSON" -> b64(data), "authenticatorData" -> b64(authData), "signature" -> b64(sig.sign()), "userHandle" -> b64(userHandle)
      ),
      "clientExtensionResults" -> ujson.Obj()
    ))
