// Makes the browser's Web Audio fit Indigo 0.22.0's audio player. Indigo still loads, decodes and plays every sound;
// this only changes what it gets when it asks the browser for an audio context. Load it before main.js.
//
// Indigo's audio player has three problems that no Indigo release fixes yet (checked up to 0.30.0-M6):
//  1. It creates a new AudioContext for every sound it decodes and never closes them, plus one more to play with.
//     With 10 sounds that is 11 contexts, each holding an audio output open.
//  2. It never calls resume(). Browsers start a context created before the player has tapped as "suspended".
//  3. If window.webkitAudioContext exists it uses it, and decodes with the old createBuffer(data, false), which
//     current browsers reject.
//
// The fix:
//  1. window.AudioContext returns one shared context, however often it is called.
//  2. Every tap, click and key press resumes that context until it is running.
//  3. When the standard AudioContext exists, webkitAudioContext is hidden so Indigo takes its standard path.
//
// Open the game with ?debug=audio to show a status line, for reports from a device.
(function () {
  'use strict';
  var Real = window.AudioContext || window.webkitAudioContext;
  if (!Real) return;

  var shared = null;
  var info = { requests: 0, state: 'not created', sounds: 0, soundsWhileNotRunning: 0, resumes: 0, error: '' };
  var panel = null;

  function render() {
    if (!panel) return;
    panel.textContent = 'audio: ' + info.state + ' | Indigo asked for a context ' + info.requests + 'x (all share one)' +
      ' | sounds ' + info.sounds + ', of which not running ' + info.soundsWhileNotRunning +
      ' | resume calls ' + info.resumes + (info.error ? ' | error ' + info.error : '');
  }

  function update() {
    info.state = shared ? shared.state : 'not created';
    render();
  }

  function create() {
    shared = new Real();
    shared.addEventListener('statechange', update);
    // Count the sounds Indigo starts, on this instance only.
    var createBufferSource = shared.createBufferSource.bind(shared);
    shared.createBufferSource = function () {
      var source = createBufferSource();
      var start = source.start.bind(source);
      source.start = function () {
        info.sounds++;
        if (shared.state !== 'running') info.soundsWhileNotRunning++;
        render();
        return start.apply(null, arguments);
      };
      return source;
    };
    update();
    return shared;
  }

  // A constructor that always hands back the same context. "new SharedAudioContext()" returns `shared`, because a
  // constructor that returns an object yields that object. The prototype is kept so instanceof still works.
  function SharedAudioContext() {
    info.requests++;
    render();
    return shared || create();
  }
  SharedAudioContext.prototype = Real.prototype;
  window.AudioContext = SharedAudioContext;
  try {
    // Indigo prefers the prefixed name and then takes a decoding path that no longer works.
    window.webkitAudioContext = undefined;
  } catch (e) {
    info.error = 'could not hide webkitAudioContext';
  }

  function resume() {
    if (!shared || shared.state === 'running' || shared.state === 'closed') return;
    info.resumes++;
    var p = shared.resume();
    if (p && p.then) p.then(update, function (e) { info.error = 'resume: ' + (e && e.message ? e.message : e); render(); });
  }

  // The events browsers accept as the start of user interaction, plus click as a late extra chance.
  ['touchend', 'pointerup', 'mousedown', 'keydown', 'click'].forEach(function (type) {
    document.addEventListener(type, resume, true);
  });
  // In the background the game stops drawing, but its music loop would keep playing, so audio pauses with the tab.
  // Coming back resumes it; browsers that refuse without a tap get the next tap instead.
  document.addEventListener('visibilitychange', function () {
    if (!document.hidden) resume();
    else if (shared && shared.state === 'running') shared.suspend();
  });

  if (/[?&]debug=audio\b/.test(window.location.search)) {
    panel = document.createElement('div');
    panel.style.cssText = 'position:fixed;left:0;right:0;bottom:0;z-index:99;background:rgba(0,0,0,.85);color:#9f9;' +
      'font:11px monospace;padding:3px 6px;pointer-events:none;word-break:break-word';
    var attach = function () { document.body.appendChild(panel); render(); };
    if (document.body) attach(); else document.addEventListener('DOMContentLoaded', attach);
  }

  window.roninAudioInfo = function () { update(); return info; };
})();
