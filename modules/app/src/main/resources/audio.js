// The game's sound layer. It does not use Indigo's audio player.
//
// Why: browsers differ a lot in what they allow. This layer is built to survive them:
//  - The Web Audio context is created inside the first tap, so it starts running (Chrome and Safari keep a context that was
//    created before any interaction suspended). Taps after that resume it if the browser suspended it again.
//  - Sounds are decoded with the standard promise API.
//  - If Web Audio is not running, or anything fails, a sound is played with an <audio> element instead. Those play inside any tap.
//  - Open the game with ?debug=audio to see a status line, useful for reporting a problem from a phone.
(function () {
  var NAMES = ['strike-hit', 'strike-whiff', 'blocked', 'parried', 'step', 'guard', 'balance-broken', 'victory', 'defeat', 'ui-click'];
  var Ctx = window.AudioContext || window.webkitAudioContext;
  var ctx = null;
  var buffers = {};
  var elements = {};
  var muted = false;
  var status = { context: Ctx ? 'not created yet' : 'unsupported', decoded: 0, web: 0, html: 0, failed: 0, error: '', last: '' };
  var panel = null;

  function render() {
    if (!panel) return;
    panel.textContent = 'audio: ' + status.context + ' | decoded ' + status.decoded + '/' + NAMES.length +
      ' | played web ' + status.web + ', html ' + status.html + ', failed ' + status.failed +
      (status.last ? ' | last ' + status.last : '') + (status.error ? ' | error ' + status.error : '') + (muted ? ' | MUTED' : '');
  }

  function fail(where, e) {
    status.error = where + ': ' + (e && e.message ? e.message : String(e));
    if (window.console) console.warn('[audio] ' + status.error);
    render();
  }

  function track() {
    status.context = ctx ? ctx.state : status.context;
    render();
  }

  // <audio> elements: a template per sound, cloned for each play so sounds can overlap.
  NAMES.forEach(function (name) {
    var a = new Audio(name + '.wav');
    a.preload = 'auto';
    elements[name] = a;
  });

  function decodeAll() {
    NAMES.forEach(function (name) {
      fetch(name + '.wav')
        .then(function (r) { if (!r.ok) throw new Error(name + ' ' + r.status); return r.arrayBuffer(); })
        .then(function (data) {
          // Older Safari only has the callback form, so support both.
          return new Promise(function (resolve, reject) {
            var p = ctx.decodeAudioData(data, resolve, reject);
            if (p && p.then) p.then(resolve, reject);
          });
        })
        .then(function (buffer) { buffers[name] = buffer; status.decoded++; render(); })
        .catch(function (e) { fail('decode ' + name, e); });
    });
  }

  // Called from inside a user gesture. Creates the context the first time, and resumes it if it was suspended.
  function unlock() {
    if (!Ctx) return;
    try {
      if (!ctx) {
        ctx = new Ctx();
        ctx.onstatechange = track;
        decodeAll();
      }
      if (ctx.state !== 'running') {
        var p = ctx.resume();
        if (p && p.then) p.then(track, function (e) { fail('resume', e); });
      }
      track();
    } catch (e) {
      fail('unlock', e);
    }
  }

  function playHtml(name, volume) {
    var template = elements[name];
    if (!template) return false;
    try {
      var sound = template.cloneNode();
      sound.volume = Math.max(0, Math.min(1, volume));
      var p = sound.play();
      if (p && p.catch) p.catch(function (e) { status.failed++; fail('html ' + name, e); });
      status.html++;
      status.last = name + ' (html)';
      render();
      return true;
    } catch (e) {
      status.failed++;
      fail('html ' + name, e);
      return false;
    }
  }

  function playWeb(name, volume) {
    if (!ctx || ctx.state !== 'running' || !buffers[name]) return false;
    try {
      var source = ctx.createBufferSource();
      source.buffer = buffers[name];
      var gain = ctx.createGain();
      gain.gain.value = volume;
      source.connect(gain);
      gain.connect(ctx.destination);
      source.start(0);
      status.web++;
      status.last = name + ' (web)';
      render();
      return true;
    } catch (e) {
      fail('web ' + name, e);
      return false;
    }
  }

  function play(name, volume) {
    if (muted) return;
    var v = typeof volume === 'number' ? volume : 1;
    // A sound can be asked for from the game loop rather than from a tap, so make another attempt to wake the context.
    if (ctx && ctx.state === 'suspended') { var r = ctx.resume(); if (r && r.catch) r.catch(function () {}); }
    if (!playWeb(name, v)) playHtml(name, v);
  }

  function setMuted(value) {
    muted = !!value;
    render();
  }

  ['pointerup', 'touchend', 'mousedown', 'click', 'keydown'].forEach(function (type) {
    document.addEventListener(type, unlock, true);
  });

  // The menu click. Combat buttons make their own sounds.
  document.addEventListener('click', function (e) {
    var button = e.target.closest && e.target.closest('button');
    if (!button || button.disabled || button.closest('.overlay-bottom')) return;
    play('ui-click', 0.7);
  }, true);

  if (/[?&]debug=audio/.test(window.location.search)) {
    panel = document.createElement('div');
    panel.style.cssText = 'position:fixed;left:0;right:0;bottom:0;z-index:99;background:rgba(0,0,0,.85);color:#9f9;font:11px monospace;padding:3px 6px;pointer-events:none;word-break:break-word';
    document.addEventListener('DOMContentLoaded', function () { document.body.appendChild(panel); render(); });
    if (document.body) { document.body.appendChild(panel); render(); }
  }

  window.roninAudio = { play: play, setMuted: setMuted, status: function () { return status; } };
})();
