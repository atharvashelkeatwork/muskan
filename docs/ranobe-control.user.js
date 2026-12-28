// ==UserScript==
// @name         RanobeControl
// @namespace   ranobecontrol
// @version     1.0.0
// @description  Remote-control ranobes.top in Firefox from a browser tab (via the RanobeControl Android app on 127.0.0.1:8765). Install in Tampermonkey / Violentmonkey / Greasemonkey.
// @match       *://ranobes.top/*
// @run-at      document-idle
// @grant       GM_xmlhttpRequest
// @grant       GM.xmlHttpRequest
// @connect     127.0.0.1
// @connect     localhost
// @downloadURL https://atharvashelkeatwork.github.io/muskan/ranobe-control.user.js
// @updateURL   https://atharvashelkeatwork.github.io/muskan/ranobe-control.user.js
// ==/UserScript==
(function () {
  'use strict';
  var BASE = 'http://127.0.0.1:8765', K = ''; // '' here: token fetched from app's loopback-only /api/token
  function findNav(dir) {
    // Real ranobes.top markup (verified from chapter dump): .rd-nav bars, a#next / a#prev,
    // bottom bar carries rel=next|prev. Prefer bottom bar (rel), then top bar (id), then text.
    var sels = dir > 0 ? ['.rd-nav a[rel~=next]', 'a#next'] : ['.rd-nav a[rel~=prev]', 'a#prev'];
    for (var i = 0; i < sels.length; i++) { var el = document.querySelector(sels[i]); if (el) return el; }
    var links = Array.prototype.slice.call(document.querySelectorAll('.rd-nav a[href]'));
    return links.find(function (a) {
      var t = (a.textContent || '').trim().toLowerCase();
      return dir > 0 ? /^next\b/.test(t) : /^(prev|previous)\b/.test(t);
    });
  }
  function run(c) {
    var page = window.innerHeight * 0.85, el;
    switch (c) {
      case 'scroll_down': window.scrollBy(0, page); break;
      case 'scroll_up': window.scrollBy(0, -page); break;
      case 'top': window.scrollTo(0, 0); break;
      case 'bottom': window.scrollTo(0, document.body.scrollHeight); break;
      case 'next': el = findNav(1); if (el) el.click(); else window.scrollTo(0, document.body.scrollHeight); break;
      case 'prev': el = findNav(-1); if (el) el.click(); else window.scrollTo(0, 0); break;
      case 'back': history.back(); break;
      case 'reload': location.reload(); break;
      case 'open': location.href = 'https://ranobes.top/'; break;
    }
  }
  function gmGet(url, done, err) {
    if (typeof GM_xmlhttpRequest === 'function') {           // Tampermonkey / Violentmonkey
      GM_xmlhttpRequest({ method: 'GET', url: url, timeout: 30000,
        onload: function (r) { done(r.responseText); }, onerror: err });
    } else if (typeof GM !== 'undefined' && GM.xmlHttpRequest) {  // Greasemonkey 4+ (Promise API)
      GM.xmlHttpRequest({ method: 'GET', url: url }).then(function (r) { done(r.responseText); }).catch(err);
    } else {
      fetch(url).then(function (r) { return r.text(); }).then(done).catch(err);
    }
  }
  // App-served copy embeds K. GitHub-Pages copy has K='' and fetches it from the app (loopback-only endpoint).
  function ensureToken(next) {
    if (K) return next();
    gmGet(BASE + '/api/token', function (txt) {
      try { K = JSON.parse(txt).token || ''; } catch (e) {}
      if (K) next(); else setTimeout(function () { ensureToken(next); }, 2000);
    }, function () { setTimeout(function () { ensureToken(next); }, 2000); });
  }
  function poll() {
    ensureToken(function () {
      gmGet(BASE + '/api/poll?k=' + K, function (txt) {
        try { var c = JSON.parse(txt).cmd; if (c) run(c); } catch (e) {}
        setTimeout(poll, 300);
      }, function () { K = ''; setTimeout(poll, 2000); });
    });
  }
  poll();
})();
