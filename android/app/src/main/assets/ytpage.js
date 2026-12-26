(function () {
  var N = window.__nika;
  if (N) return;
  N = window.__nika = { on: false, el: null, ctx: null, kind: 'all', lvl: 1, eq: [], tries: 0, err: '' };
  var F = [300, 600, 1200, 2400];
  N.v = function () {
    var a = document.querySelectorAll('video'), b = null;
    for (var i = 0; i < a.length; i++) if (!b || a[i].readyState > b.readyState) b = a[i];
    return b;
  };
  N.ad = function () { return !!document.querySelector('.ad-showing,.ad-interrupting'); };
  N.hook = function () {
    var v = N.v();
    if (!v || !v.readyState) return false;
    if (N.el === v) { if (N.ctx.state !== 'running') N.ctx.resume(); return true; }
    try {
      if (!N.ctx) {
        N.ctx = new (window.AudioContext || window.webkitAudioContext)();
        var last = null;
        for (var i = 0; i < F.length; i++) {
          var f = N.ctx.createBiquadFilter();
          f.type = 'peaking'; f.frequency.value = F[i]; f.Q.value = 1.6; f.gain.value = 0;
          if (last) last.connect(f);
          last = f; N.eq.push(f);
        }
        N.gain = N.ctx.createGain();
        last.connect(N.gain); N.gain.connect(N.ctx.destination);
        N.pr = N.ctx.createScriptProcessor(4096, 2, 1);
        N.pr.onaudioprocess = function (e) {
          var el = N.el;
          if (!N.on || !el || el.paused || N.ad()) return;
          var b = e.inputBuffer, l = b.getChannelData(0), r = b.numberOfChannels > 1 ? b.getChannelData(1) : l;
          var s = '';
          for (var i = 0; i < l.length; i++) {
            var x = Math.round((l[i] + r[i]) * 16383);
            x = x > 32767 ? 32767 : x < -32768 ? -32768 : x;
            s += String.fromCharCode(x & 255, (x >> 8) & 255);
          }
          try { NikaPcm.pcm(btoa(s), Math.round(b.sampleRate)); } catch (z) { }
        };
        N.pr.connect(N.ctx.destination);
      }
      if (N.src) { try { N.src.disconnect(); } catch (z) { } }
      N.src = v.__nikaSrc || (v.__nikaSrc = N.ctx.createMediaElementSource(v));
      N.src.connect(N.eq[0]); N.src.connect(N.pr);
      N.el = v;
      if (N.ctx.state !== 'running') N.ctx.resume();
      N.apply();
      return true;
    } catch (z) { N.err = String(z); return false; }
  };
  N.apply = function () {
    if (!N.ctx || !N.gain) return;
    var t = N.ctx.currentTime, voice = N.kind === 'voice', g = Math.max(0, Math.min(1, N.lvl));
    var db = voice && g < 0.999 ? 0.8 * Math.max(-30, 20 * Math.log(Math.max(g, 0.03)) / Math.LN10) : 0;
    for (var i = 0; i < N.eq.length; i++) N.eq[i].gain.setTargetAtTime(db, t, 0.05);
    N.gain.gain.setTargetAtTime(voice ? 1 : g, t, 0.05);
  };
  N.duck = function (kind, lvl) { N.kind = kind; N.lvl = lvl; N.apply(); };
  N.tap = function (on) { N.on = on; if (on) N.hook(); };
  N.play = function () { var v = N.v(); if (v) { var p = v.play(); if (p && p['catch']) p['catch'](function () { }); } };
  N.pause = function () { var v = N.v(); if (v) v.pause(); };
  N.seek = function (d) {
    var v = N.v();
    if (!v || N.ad()) return;
    var t = v.currentTime + d;
    v.currentTime = Math.max(0, isFinite(v.duration) ? Math.min(t, v.duration - 1) : t);
  };
  N.st = function () {
    var v = N.v(), pr = window.ytInitialPlayerResponse, ps = pr && pr.playabilityStatus || {}, vd = pr && pr.videoDetails || {};
    var ready = !!(v && v.readyState > 1);
    if (N.on) N.hook();
    if (ready && !N.started) {
      if (v.muted) v.muted = false;
      if (!v.paused && v.currentTime > 0) N.started = true;
      else if (v.paused && N.tries++ < 6) N.play();
    }
    return JSON.stringify({
      has: ready, t: v ? v.currentTime || 0 : 0, d: v && isFinite(v.duration) ? v.duration : 0,
      play: !!(v && !v.paused && !v.ended), end: !!(v && v.ended), ad: N.ad(), started: !!N.started,
      status: String(ps.status || ''), why: String(ps.reason || ''), title: String(vd.title || document.title || ''),
      audio: N.ctx ? N.ctx.state : '', err: N.err
    });
  };
})();
