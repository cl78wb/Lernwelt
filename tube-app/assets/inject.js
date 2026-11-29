(function () {
  if (window.__tubePlus) return;
  window.__tubePlus = true;

  // ---------- 1) Hintergrund-Wiedergabe: Seite glaubt immer, sie sei sichtbar ----------
  try {
    Object.defineProperty(document, 'hidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(document, 'visibilityState', { get: function () { return 'visible'; }, configurable: true });
    Object.defineProperty(document, 'webkitHidden', { get: function () { return false; }, configurable: true });
    Object.defineProperty(document, 'webkitVisibilityState', { get: function () { return 'visible'; }, configurable: true });
    document.hasFocus = function () { return true; };
  } catch (e) {}
  ['visibilitychange', 'webkitvisibilitychange'].forEach(function (ev) {
    window.addEventListener(ev, function (e) { e.stopImmediatePropagation(); }, true);
    document.addEventListener(ev, function (e) { e.stopImmediatePropagation(); }, true);
  });
  window.addEventListener('blur', function (e) {
    if (e.target === window) e.stopImmediatePropagation();
  }, true);

  // ---------- 2) Kosmetischer Werbefilter (CSS) ----------
  var css = [
    'ytm-promoted-sparkles-web-renderer', 'ytm-promoted-sparkles-text-search-renderer',
    'ytm-promoted-video-renderer', 'ytm-companion-ad-renderer', 'ytm-companion-slot',
    'ytm-ad-slot-renderer', 'ad-slot-renderer', 'ytd-ad-slot-renderer', 'ytd-in-feed-ad-layout-renderer',
    'ytd-banner-promo-renderer', 'ytd-statement-banner-renderer', 'ytd-promoted-sparkles-web-renderer',
    'ytd-display-ad-renderer', 'ytd-companion-slot-renderer', 'ytd-action-companion-ad-renderer',
    'ytm-mealbar-promo-renderer', 'ytm-statement-banner-renderer', 'ytm-paid-content-overlay-renderer',
    'ytm-rich-item-renderer:has(ad-slot-renderer)', 'ytm-rich-item-renderer:has(ytm-ad-slot-renderer)',
    'ytd-rich-item-renderer:has(ytd-ad-slot-renderer)', 'ytm-item-section-renderer:has(ytm-ad-slot-renderer)',
    '#player-ads', '#masthead-ad', '.ytp-ad-overlay-container', '.ytp-ad-overlay-slot',
    '.ytp-ad-image-overlay', '.ytp-ad-text-overlay', '.video-ads', '.ytm-promoted-sparkles-web-renderer',
    'ytm-upsell-dialog-renderer', '.mealbar-promo-renderer', 'ytm-app-promo-renderer',
    '.open-app-button', 'ytm-open-app-button', '.ytm-autonav-bar ~ .open-app'
  ].join(',') + '{display:none!important;}';
  function addStyle() {
    if (document.getElementById('__tubeplus_css')) return;
    var s = document.createElement('style');
    s.id = '__tubeplus_css';
    s.textContent = css;
    (document.head || document.documentElement).appendChild(s);
  }
  addStyle();
  document.addEventListener('DOMContentLoaded', addStyle);

  // ---------- 3) Video-Werbung überspringen ----------
  var mutedByUs = false;
  function skipAds() {
    var player = document.querySelector('#movie_player, .html5-video-player');
    var video = document.querySelector('video');
    if (!player || !video) return;
    var isAd = player.classList.contains('ad-showing') || player.classList.contains('ad-interrupting');
    if (isAd) {
      if (!video.muted) { video.muted = true; mutedByUs = true; }
      if (isFinite(video.duration) && video.duration > 0 && video.currentTime < video.duration - 0.2) {
        video.currentTime = video.duration - 0.1;
      }
      var btn = document.querySelector('.ytp-ad-skip-button, .ytp-ad-skip-button-modern, .ytp-skip-ad-button, ' +
        '.ytp-ad-skip-button-container button, .ytm-skip-ad-button, button[class*="skip-ad"]');
      if (btn) btn.click();
    } else if (mutedByUs) {
      video.muted = false;
      mutedByUs = false;
    }
    var overlayClose = document.querySelector('.ytp-ad-overlay-close-button');
    if (overlayClose) overlayClose.click();
  }
  setInterval(skipAds, 250);

  // ---------- 4) Brücke zur App (Benachrichtigung, Sperrbildschirm, Bild-im-Bild) ----------
  function title() {
    var el = document.querySelector('.slim-video-information-title, .slim-video-metadata-title, ' +
      'h1.ytd-watch-metadata, .title.style-scope.ytd-video-primary-info-renderer');
    var t = el ? el.textContent.trim() : document.title.replace(/ - YouTube$/, '');
    return t || 'Tube+';
  }
  function report() {
    var v = document.querySelector('video');
    if (!window.TubePlus || !v) return;
    var player = document.querySelector('#movie_player, .html5-video-player');
    var isAd = player && player.classList.contains('ad-showing');
    window.TubePlus.onState(!v.paused && !v.ended, isAd ? 'Werbung wird übersprungen …' : title());
  }
  ['play', 'playing', 'pause', 'ended', 'loadedmetadata'].forEach(function (ev) {
    document.addEventListener(ev, report, true);
  });

  window.__tubePlusCtl = {
    play: function () { var v = document.querySelector('video'); if (v) v.play(); },
    pause: function () { var v = document.querySelector('video'); if (v) v.pause(); },
    toggle: function () { var v = document.querySelector('video'); if (v) { v.paused ? v.play() : v.pause(); } },
    seek: function (s) { var v = document.querySelector('video'); if (v) v.currentTime = Math.max(0, v.currentTime + s); },
    next: function () {
      var b = document.querySelector('.ytp-next-button, button[aria-label*="Nächstes"], button[aria-label*="Next"], ' +
        '.player-controls-middle button:last-child');
      if (b) b.click();
    },
    isPlaying: function () { var v = document.querySelector('video'); return !!(v && !v.paused && !v.ended); }
  };
})();
