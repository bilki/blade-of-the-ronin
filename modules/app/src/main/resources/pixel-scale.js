// Keeps pixel art on whole device pixels. The 480x270 canvas is drawn at the largest whole number of device pixels
// per scene pixel that fits the stage (--scene-px); text in the Kenzan pixel fonts uses whole device pixels too
// (--text-px, about 1.25 CSS px, for the text face; --ui-px, about 1 CSS px, for the display face). Fractional scales make some pixel rows thicker than others.
(function () {
  var root = document.documentElement;
  var observed = null;
  function apply() {
    var dpr = window.devicePixelRatio || 1;
    var stage = document.querySelector('.stage');
    var w = stage && stage.clientWidth ? stage.clientWidth : window.innerWidth;
    var h = stage && stage.clientHeight ? stage.clientHeight : window.innerHeight;
    var k = Math.max(1, Math.floor(Math.min((w * dpr) / 480, (h * dpr) / 270) + 1e-6));
    root.style.setProperty('--scene-px', k / dpr + 'px');
    root.style.setProperty('--text-px', Math.max(1, Math.ceil(dpr * 1.25 - 1e-6)) / dpr + 'px');
    // Display-face text outside the canvas (headings, buttons) is about 1 CSS px per font pixel: it is wide.
    root.style.setProperty('--ui-px', Math.max(1, Math.round(dpr)) / dpr + 'px');
    // The narrow side columns: about 0.75 CSS px, so a word like STRIKE fits.
    root.style.setProperty('--btn-px', Math.max(1, Math.round(dpr * 0.75)) / dpr + 'px');
    if (stage && stage !== observed && window.ResizeObserver) {
      observed = stage;
      new ResizeObserver(apply).observe(stage);
    }
  }
  window.addEventListener('resize', apply);
  // The stage only exists once the app has rendered; look for it until it does.
  (function wait() { apply(); if (!observed) requestAnimationFrame(wait); })();
})();
