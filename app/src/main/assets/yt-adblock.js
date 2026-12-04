/*
 * Ad blocking for the car YouTube screen, adapted from assets/aay.js of
 * https://github.com/N2K02/AAYoutube
 *
 * MIT License, Copyright (c) 2026 N2K02
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in all
 * copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
 * SOFTWARE.
 */
(function () {
  if (window.__carAdBlock) return;
  window.__carAdBlock = true;

  // 1. Remove ad data from YouTube's responses before the player sees it.
  var AD_KEYS = ['adPlacements', 'playerAds', 'adSlots', 'adBreakHeartbeatParams'];
  function strip(o, depth) {
    if (!o || typeof o !== 'object') return o;
    depth = depth || 0;
    if (depth > 4) return o;
    for (var i = 0; i < AD_KEYS.length; i++) {
      if (AD_KEYS[i] in o) { try { delete o[AD_KEYS[i]]; } catch (e) {} }
    }
    if (o.playerResponse) strip(o.playerResponse, depth + 1);
    if (o.response) strip(o.response, depth + 1);
    if (Array.isArray(o)) { for (var j = 0; j < o.length && j < 5; j++) strip(o[j], depth + 1); }
    return o;
  }

  var origParse = JSON.parse;
  JSON.parse = function (text, reviver) {
    var o = origParse.call(JSON, text, reviver);
    try { strip(o); } catch (e) {}
    return o;
  };

  var origFetch = window.fetch;
  window.fetch = function (input) {
    var url = typeof input === 'string' ? input : ((input && input.url) || '');
    var p = origFetch.apply(this, arguments);
    if (!/\/youtubei\/v1\/(player|next|browse|search|get_watch)/.test(url)) return p;
    return p.then(function (res) {
      if (!res.ok) return res;
      return res.clone().json().then(function (j) {
        strip(j);
        return new Response(JSON.stringify(j), { status: res.status, statusText: res.statusText, headers: res.headers });
      }).catch(function () { return res; });
    });
  };

  try {
    var initial;
    Object.defineProperty(window, 'ytInitialPlayerResponse', {
      configurable: true,
      get: function () { return initial; },
      set: function (v) { initial = strip(v); }
    });
  } catch (e) {}

  // 2. Hide ad slots.
  var CSS =
    'ytm-promoted-sparkles-web-renderer,ytm-promoted-video-renderer,ytm-companion-slot,ytm-ad-slot-renderer,' +
    'ad-slot-renderer,ytd-ad-slot-renderer,#player-ads,.video-ads,.ytp-ad-module,.ytp-ad-overlay-container,' +
    'ytm-statement-banner-renderer,ytm-mealbar-promo-renderer,ytm-app-promo-renderer' +
    '{display:none!important}';

  // 3. Skip an ad that still gets through, then restore the video.
  var sped = false, rate = 1, muted = false;
  function tick() {
    if (!document.getElementById('car-adblock-css') && document.documentElement) {
      var style = document.createElement('style');
      style.id = 'car-adblock-css';
      style.textContent = CSS;
      document.documentElement.appendChild(style);
    }
    var player = document.querySelector('.html5-video-player');
    var video = document.querySelector('video');
    if (!player || !video) return;
    if (player.classList.contains('ad-showing')) {
      var skip = player.querySelector('.ytp-skip-ad-button,.ytp-ad-skip-button,.ytp-ad-skip-button-modern');
      if (skip) skip.click();
      if (!sped) { rate = video.playbackRate || 1; muted = video.muted; sped = true; }
      video.muted = true;
      video.playbackRate = 16;
    } else if (sped) {
      sped = false;
      video.playbackRate = rate;
      video.muted = muted;
    }
  }
  setInterval(tick, 300);
})();
