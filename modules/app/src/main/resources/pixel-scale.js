// Keeps pixel art on whole device pixels, and leaves room for the side columns.
//
// --scene-px: CSS px per canvas pixel. The 480x270 canvas is drawn at a whole number of device pixels per scene
//   pixel: the largest that still leaves the two side columns their minimum width beside it, or, when even 1x
//   leaves no such room (16:9 and narrower screens), the largest that fits, with the columns over its edges.
// --rows: how many of the canvas's 270 rows are shown. The bottom of the scene is empty grass, so when the height
//   is short (a browser bar) up to 54 rows are cut off to keep the next scale step.
// --gutter: width of each side column, in CSS px.
// --text-px, --ui-px, --btn-px: CSS px per font pixel for the Kenzan fonts (whole device pixels): about 1.25 CSS px
//   for the text face, 1 for headings, 0.75 in side columns narrower than 90 CSS px.
// Fractional scales make some pixel rows thicker than others.
(function () {
  var MIN_GUTTER = 0;  // the controls lie over the scene's bottom corners (only ground there), so no margin is needed
  // The columns may lie over the canvas's outer edge: a fighter's body starts 16 scene px into the end cells, so
  // 14 scene px on each side hold nothing but sky and ground.
  var EDGE = 0;
  var MIN_ROWS = 216;
  var FEET = 178;      // scene row of the fighters' feet: the controls must fit below it
  var PADS = 128;      // CSS px the bottom-corner controls need  // scene rows that must stay: everything drawn, the step arrows' tap zones included, is above
  var root = document.documentElement;
  var observed = null;
  // Camera cutouts and rounded corners: the duel uses the whole screen, and only the side columns keep clear of them.
  var probe = document.createElement('div');
  probe.style.cssText = 'position:fixed;visibility:hidden;pointer-events:none;padding:env(safe-area-inset-top) env(safe-area-inset-right) env(safe-area-inset-bottom) env(safe-area-inset-left)';
  function insets() {
    if (!probe.isConnected && document.body) document.body.appendChild(probe);
    // Browser tests set window.__roninInsets to stand in for a camera cutout, which headless browsers do not have.
    if (window.__roninInsets) return window.__roninInsets;
    var s = getComputedStyle(probe);
    return { top: parseFloat(s.paddingTop) || 0, right: parseFloat(s.paddingRight) || 0, bottom: parseFloat(s.paddingBottom) || 0, left: parseFloat(s.paddingLeft) || 0 };
  }
  function devicePx(css, dpr) { return Math.max(1, Math.round(css * dpr)) / dpr + 'px'; }
  function apply() {
    var dpr = window.devicePixelRatio || 1;
    var stage = document.querySelector('.stage');
    var w = stage && stage.clientWidth ? stage.clientWidth : window.innerWidth;
    var inset = insets();
    var h = (stage && stage.clientHeight ? stage.clientHeight : window.innerHeight) - inset.top - inset.bottom;
    var side = Math.max(inset.left, inset.right);
    // The canvas sits at the top of the stage; the controls sit at its bottom corners, under the fighters' feet.
    var below = function (k) { return h - (FEET * k) / dpr >= PADS - 1e-6; };
    var fits = function (k, room) {
      return (480 * k) / dpr + 2 * (room + side) <= w + 2 * ((EDGE * k) / dpr) + 1e-6 && (MIN_ROWS * k) / dpr <= h + 1e-6 && below(k);
    };
    var top = Math.max(1, Math.floor(Math.min((w * dpr) / 480, (h * dpr) / MIN_ROWS) + 1e-6));
    var k = top;
    while (k > 1 && !fits(k, MIN_GUTTER)) k--;
    var beside = fits(k, MIN_GUTTER);
    if (!beside) k = top;
    var rows = Math.min(270, Math.floor((h * dpr) / k + 1e-6));
    var canvas = (480 * k) / dpr;
    // Beside the canvas, the column takes the margin, reaching at most EDGE scene px over the canvas, and at least
    // its minimum width plus the cutout.
    var gutter = beside ? Math.max(MIN_GUTTER + side, (w - canvas) / 2) : Math.min(104, Math.max(60, w * 0.09));
    root.style.setProperty('--scene-px', k / dpr + 'px');
    root.style.setProperty('--gutter', gutter + 'px');
    root.style.setProperty('--inset-left', inset.left + 'px');
    root.style.setProperty('--inset-right', inset.right + 'px');
    root.style.setProperty('--rows', String(rows));
    root.dataset.gutters = beside ? 'beside' : 'over';
    root.style.setProperty('--text-px', Math.max(1, Math.ceil(dpr * 1.25 - 1e-6)) / dpr + 'px');
    root.style.setProperty('--ui-px', devicePx(1, dpr));
    root.style.setProperty('--btn-px', devicePx(gutter - side >= 90 ? 1 : 0.75, dpr));
    if (stage && stage !== observed && window.ResizeObserver) {
      observed = stage;
      new ResizeObserver(apply).observe(stage);
    }
  }
  window.addEventListener('resize', apply);
  // The stage only exists once the app has rendered; look for it until it does.
  (function wait() { apply(); if (!observed) requestAnimationFrame(wait); })();
})();
