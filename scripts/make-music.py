#!/usr/bin/env python3
"""Composes the two background loops into assets/audio/. No samples are used: every instrument is synthesised.

  music-menu.mp3  title and selection screens: koto, shakuhachi and a quiet reed drone, 60 BPM, 48 s
  music-duel.mp3  tutorial and duels: a slow taiko heartbeat under a tense koto figure, 80 BPM, 48 s

Both use the in scale on D (D Eb G A Bb), the scale of much Edo-period koto music. Each loop is rendered with its
tails (note releases and reverb) wrapped around to the start, so it repeats without a seam. The game plays them
quietly under the sound effects; the files themselves are mastered to an even level.

Needs ffmpeg with libmp3lame to encode: on the PATH, in $FFMPEG, or from the imageio-ffmpeg Python package.
Run `python3 scripts/make-music.py`; add `--wav DIR` to keep the uncompressed masters.
"""
import array
import math
import os
import random
import shutil
import struct
import subprocess
import sys
import tempfile
import wave

RATE = 44100
OUT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "assets", "audio")
BITRATE = "80k"
TAIL = 6.0  # seconds rendered past the loop end, then folded back onto its start

NAMES = {"C": 0, "D": 2, "Eb": 3, "E": 4, "F": 5, "G": 7, "A": 9, "Bb": 10, "B": 11}


def hz(note):
    """'D4' or 'Bb3' to a frequency, A4 = 440 Hz."""
    name, octave = note[:-1], int(note[-1])
    midi = 12 * (octave + 1) + NAMES[name]
    return 440.0 * 2 ** ((midi - 69) / 12)


def buffer(seconds):
    return array.array("d", bytes(8 * int(seconds * RATE)))


def add(into, sound, at_seconds, gain=1.0):
    """Mixes `sound` into `into` from `at_seconds`; whatever runs past the end is dropped."""
    start = int(at_seconds * RATE)
    end = min(len(into), start + len(sound))
    for i in range(start, end):
        into[i] += sound[i - start] * gain


def lowpass(xs, cutoff):
    a = 1.0 - math.exp(-2.0 * math.pi * cutoff / RATE)
    out, y = array.array("d", xs), 0.0
    for i, x in enumerate(xs):
        y += a * (x - y)
        out[i] = y
    return out


def highpass(xs, cutoff):
    low = lowpass(xs, cutoff)
    return array.array("d", (x - l for x, l in zip(xs, low)))


# --- instruments --------------------------------------------------------------------------------


def koto(rng, freq, seconds=3.0, brightness=2600.0, t60=2.4):
    """A plucked silk string: Karplus-Strong with an allpass for exact tuning."""
    n = int(seconds * RATE)
    period = RATE / freq
    delay = int(period - 0.6)
    frac = period - 0.5 - delay  # the two-point average adds half a sample
    c = (1.0 - frac) / (1.0 + frac)
    g = 0.001 ** (1.0 / (freq * t60))
    pluck = lowpass([rng.uniform(-1.0, 1.0) for _ in range(delay + 1)], brightness)
    y = array.array("d", bytes(8 * n))
    for i in range(delay + 1):
        y[i] = pluck[i]
    ax = ay = 0.0
    for i in range(delay + 1, n):
        v = g * 0.5 * (y[i - delay] + y[i - delay - 1])
        w = c * v + ax - c * ay
        ax, ay = v, w
        y[i] = w
    fade = int(0.003 * RATE)
    for i in range(fade):
        y[i] *= i / fade
        y[n - 1 - i] *= i / fade
    return y


def shakuhachi(rng, freq, seconds, swell=0.25):
    """A bamboo flute: a breathy tone that scoops up into pitch and grows a late vibrato."""
    release = 0.6
    n = int((seconds + release) * RATE)
    breath = highpass(lowpass([rng.uniform(-1.0, 1.0) for _ in range(n)], freq * 3.0), freq * 0.7)
    out = array.array("d", bytes(8 * n))
    phase, two_pi = 0.0, 2.0 * math.pi
    attack = 0.35
    for i in range(n):
        t = i / RATE
        if t < attack:
            e = math.sin(0.5 * math.pi * t / attack) ** 2
        elif t < seconds:
            e = 1.0 + swell * math.sin(math.pi * (t - attack) / max(0.01, seconds - attack))
        else:
            e = math.cos(0.5 * math.pi * min(1.0, (t - seconds) / release)) ** 2
        scoop = -45.0 * math.exp(-t / 0.12)
        depth = 16.0 * min(1.0, max(0.0, (t - 0.7) / 0.8))
        cents = scoop + depth * math.sin(two_pi * 5.1 * t)
        phase += two_pi * freq * 2 ** (cents / 1200.0) / RATE
        tone = math.sin(phase) + 0.22 * math.sin(2 * phase) + 0.07 * math.sin(3 * phase)
        chiff = 1.0 + 2.5 * math.exp(-t / 0.06)
        out[i] = e * (tone + 0.3 * chiff * breath[i])
    return out


SINE = [math.sin(2.0 * math.pi * i / 4096) for i in range(4096)]


def reed_drone(notes, seconds, fade=4.0):
    """A soft held chord of reeds, after the sho of court music: a few harmonics each, slowly breathing."""
    n = int(seconds * RATE)
    out = array.array("d", bytes(8 * n))
    partials = [(1.0, 1.0), (2.0, 0.35), (3.0, 0.12)]
    for k, note in enumerate(notes):
        f = hz(note)
        for mult, gain in partials:
            for detune in (-0.15, 0.15):
                step = 4096.0 * (f * mult + detune) / RATE
                pos = 1000.0 * k + 517.0 * mult
                g = gain * 0.5
                for i in range(n):
                    out[i] += g * SINE[int(pos) & 4095]
                    pos += step
    rise = int(fade * RATE)
    for i in range(n):
        t = i / RATE
        breathe = 0.85 + 0.15 * math.sin(2.0 * math.pi * t / 7.0)
        edge = min(1.0, i / rise, (n - 1 - i) / rise)
        out[i] *= breathe * math.sin(0.5 * math.pi * edge) ** 2 / len(notes)
    return out


def taiko(rng, strength=1.0):
    """A large drum struck in the middle: a falling low tone, its first overtone, and the skin."""
    n = int(0.9 * RATE)
    out = array.array("d", bytes(8 * n))
    skin = highpass(lowpass([rng.uniform(-1.0, 1.0) for _ in range(n)], 900.0), 140.0)
    phase = phase2 = 0.0
    for i in range(n):
        t = i / RATE
        f = 62.0 + 38.0 * math.exp(-t / 0.05)
        phase += 2.0 * math.pi * f / RATE
        phase2 += 2.0 * math.pi * f * 2.27 / RATE
        body = math.sin(phase) * math.exp(-t / 0.32) + 0.45 * math.sin(phase2) * math.exp(-t / 0.14)
        x = body + 0.5 * skin[i] * math.exp(-t / 0.03)
        out[i] = math.tanh(1.8 * x * strength) * min(1.0, t / 0.0015)  # the drive adds overtones a phone can play
    return out


def ka(rng):
    """The stick on the drum's rim: a short dry knock."""
    n = int(0.08 * RATE)
    noise = highpass(lowpass([rng.uniform(-1.0, 1.0) for _ in range(n)], 4200.0), 1200.0)
    return array.array(
        "d", ((0.6 * math.sin(2.0 * math.pi * 1750.0 * i / RATE) + noise[i]) * math.exp(-i / RATE / 0.012) for i in range(n))
    )


# --- mixing -------------------------------------------------------------------------------------


def fold(xs, loop_samples):
    """Wraps everything past the loop end onto its start, so the loop is seamless."""
    out = array.array("d", xs[:loop_samples])
    for i in range(loop_samples, len(xs)):
        out[i % loop_samples] += xs[i]
    return out


def reverb(xs, wet, feedback=0.84, damp=0.3):
    """A small hall (Schroeder: four damped combs, two allpasses), run over the loop twice so its tail wraps too."""
    n = len(xs)
    combs = [1557, 1617, 1491, 1422]
    acc = array.array("d", bytes(8 * n))
    for d in combs:
        line = [0.0] * d
        store, pos = 0.0, 0
        for lap in range(2):
            for i in range(n):
                y = line[pos]
                store = y * (1.0 - damp) + store * damp
                line[pos] = xs[i] + store * feedback
                pos = pos + 1 if pos + 1 < d else 0
                if lap:
                    acc[i] += y
    for d in (556, 225):
        line = [0.0] * d
        pos = 0
        out = array.array("d", bytes(8 * n))
        for lap in range(2):
            for i in range(n):
                b = line[pos]
                x = acc[i]
                line[pos] = x + b * 0.5
                pos = pos + 1 if pos + 1 < d else 0
                if lap:
                    out[i] = b - x
        acc = out
    return array.array("d", (x + wet * 0.25 * r for x, r in zip(xs, acc)))


def master(xs, rms_db=-19.0, ceiling=0.7):
    """Removes DC, sets an even loudness, and rounds off any peak above the ceiling."""
    mean = sum(xs) / len(xs)
    rms = math.sqrt(sum((x - mean) ** 2 for x in xs) / len(xs)) or 1.0
    g = 10 ** (rms_db / 20) / rms
    return array.array("d", (ceiling * math.tanh((x - mean) * g / ceiling) for x in xs))


class Score:
    def __init__(self, bpm, beats):
        self.beat = 60.0 / bpm
        self.length = beats * self.beat
        self.buses = {}

    def bus(self, name):
        if name not in self.buses:
            self.buses[name] = buffer(self.length + TAIL)
        return self.buses[name]

    def put(self, bus, beat, sound, gain=1.0):
        add(self.bus(bus), sound, beat * self.beat, gain)

    def render(self, gains, wet):
        loop = int(self.length * RATE)
        mix = buffer(self.length + TAIL)
        for name, gain in gains.items():
            for i, x in enumerate(self.buses[name]):
                mix[i] += x * gain
        return master(reverb(fold(mix, loop), wet))


# --- the pieces ---------------------------------------------------------------------------------


def menu():
    """'Mist on the pass': open fifths under the strings, two flute phrases."""
    rng = random.Random(11)
    s = Score(bpm=60, beats=48)
    for start, length, notes in [(0, 18, ["A3", "D4", "A4"]), (14, 12, ["G3", "D4", "G4"]), (22, 12, ["Bb3", "D4", "A4"]), (30, 22, ["A3", "D4", "A4"])]:
        s.put("drone", start, reed_drone(notes, length * s.beat))

    def phrase(start, notes):
        for beat, note, vel in notes:
            s.put("koto", start + beat, koto(rng, hz(note)), vel)

    first = [(0, "D4", 0.8), (1, "A4", 0.6), (1.5, "Bb4", 0.5), (2, "A4", 0.6), (3, "D5", 0.7), (5, "Eb5", 0.45),
             (5.5, "D5", 0.5), (6, "A4", 0.6), (8, "G4", 0.55), (9, "A4", 0.5), (11, "D4", 0.7)]
    phrase(0, first)
    phrase(16, [(0, "G4", 0.75), (1, "D5", 0.6), (2, "Eb5", 0.45), (2.5, "D5", 0.5), (3, "Bb4", 0.6), (5, "A4", 0.55),
                (6, "G4", 0.5), (8, "Bb3", 0.65), (9, "D4", 0.55), (9.5, "A4", 0.55), (11, "Bb4", 0.5), (12, "A4", 0.5),
                (14, "G4", 0.45)])
    phrase(32, first[:7] + [(8, "A4", 0.5), (10, "D4", 0.6)])
    for beat, length, note in [(10, 3, "A4"), (13, 1, "Bb4"), (14, 2.5, "A4"), (16.5, 1.5, "G4"), (18, 4, "D4"),
                               (34, 2, "D5"), (36, 1, "Eb5"), (37, 3, "D5"), (40, 1.5, "A4"), (41.5, 1, "Bb4"), (42.5, 4, "A4")]:
        s.put("flute", beat, shakuhachi(rng, hz(note), length * s.beat))
    return s.render({"drone": 0.32, "koto": 0.5, "flute": 0.14}, wet=0.9)


def duel():
    """'Ma', the held breath before the cut: a taiko heartbeat, a koto figure that will not resolve."""
    rng = random.Random(23)
    s = Score(bpm=80, beats=64)
    for start, length, notes in [(0, 34, ["D4", "A4"]), (30, 20, ["Eb4", "Bb4"]), (46, 22, ["D4", "A4"])]:
        s.put("drone", start, reed_drone(notes, length * s.beat, fade=5.0))
    for bar in range(16):
        b = bar * 4
        s.put("taiko", b, taiko(rng, 1.0), 0.9)
        s.put("taiko", b + 0.5, taiko(rng, 0.7), 0.55)
        if bar % 4 == 3:
            for beat, vel in [(2, 0.45), (2.5, 0.5), (3, 0.6), (3.5, 0.75)]:
                s.put("taiko", b + beat, taiko(rng, vel), vel)
        else:
            s.put("ka", b + 2, ka(rng), 0.5)
        low = bar % 2 == 1
        root, step = ("A3", "Bb3") if low else ("D4", "Eb4")
        for beat, note, vel in [(0, root, 0.6), (1.5, root, 0.4), (2, step, 0.5), (3, root, 0.38)]:
            s.put("koto", b + beat, koto(rng, hz(note), t60=1.6, brightness=2000.0), vel)
        if bar in (4, 12):
            s.put("koto", b + 1, koto(rng, hz("A5" if bar == 4 else "Bb5"), t60=2.6), 0.45)
    for beat, length, note in [(16, 4, "D5"), (20, 1, "Eb5"), (21, 3, "D5"), (24, 2, "A4"), (26, 1, "Bb4"), (27, 5, "A4"),
                               (49, 3, "G4"), (52, 1, "A4"), (53, 2, "Bb4"), (55, 1, "A4"), (56, 6, "D4")]:
        s.put("flute", beat, shakuhachi(rng, hz(note), length * s.beat, swell=0.35))
    return s.render({"drone": 0.22, "taiko": 0.55, "ka": 0.12, "koto": 0.38, "flute": 0.12}, wet=0.6)


PIECES = {"music-menu": menu, "music-duel": duel}


def find_ffmpeg():
    found = os.environ.get("FFMPEG") or shutil.which("ffmpeg")
    if found:
        return found
    try:
        import imageio_ffmpeg

        return imageio_ffmpeg.get_ffmpeg_exe()
    except ImportError:
        sys.exit("ffmpeg not found: install it, set $FFMPEG, or pip install imageio-ffmpeg")


def write_wav(path, samples):
    with wave.open(path, "w") as f:
        f.setnchannels(1)
        f.setsampwidth(2)
        f.setframerate(RATE)
        f.writeframes(struct.pack("<%dh" % len(samples), *[int(max(-1.0, min(1.0, s)) * 32767) for s in samples]))


if __name__ == "__main__":
    keep = sys.argv[sys.argv.index("--wav") + 1] if "--wav" in sys.argv else None
    ffmpeg = find_ffmpeg()
    os.makedirs(OUT, exist_ok=True)
    with tempfile.TemporaryDirectory() as tmp:
        for name, compose in PIECES.items():
            samples = compose()
            wav = os.path.join(keep or tmp, name + ".wav")
            if keep:
                os.makedirs(keep, exist_ok=True)
            write_wav(wav, samples)
            mp3 = os.path.join(OUT, name + ".mp3")
            subprocess.run([ffmpeg, "-y", "-loglevel", "error", "-i", wav, "-ac", "1", "-codec:a", "libmp3lame", "-b:a", BITRATE, mp3], check=True)
            print("%-11s %5.1f s %5d KB" % (name, len(samples) / RATE, os.path.getsize(mp3) // 1024))
