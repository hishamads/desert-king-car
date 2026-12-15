/* «ملك الصحراء» inside the CoMaps car app. Runs after the web app has loaded and hands its guidance
 * to the CoMaps map. The site itself is not changed, so the iPhone version stays as it is. */
(function () {
  if (window.__dkHybrid || !window.DKCar || typeof Guide === 'undefined') return;
  window.__dkHybrid = true;

  // The car version has no radar.
  var css = document.createElement('style');
  css.textContent = '[data-act="view-toggle"],.layer-card[data-layer="radar"]{display:none!important}';
  document.head.appendChild(css);
  var view0 = window.setView;
  window.setView = function (mode, auto) { return view0(mode === 'radar' && MapView.map ? 'map' : mode, auto); };

  // Dark when the CoMaps map is dark.
  Night.dark = function () { return DKCar.isNight(); };
  window.dkTheme = function () { Night.apply(true); };
  Night.apply(true);

  var xy = function (p) { return { lat: p.lat, lon: p.lon, name: p.name || '' }; };
  var line = function (name, pts) { DKCar.follow(JSON.stringify({ name: name || '', pts: pts })); UI.closeSheet(); };

  // To a place: CoMaps' own route and voice.
  Guide.setPoint = function (name, lat, lon) {
    DKCar.route(JSON.stringify({ dest: { lat: lat, lon: lon, name: name }, stops: [] })); UI.closeSheet();
  };
  // Along a saved track, forwards or back.
  Guide.setTrack = function (name, segments, reverse) {
    var pts = segments.flat().map(function (p) { return [p[0], p[1]]; });
    if (reverse) pts.reverse();
    if (pts.length < 2) { UI.toast('المسار لا يحتوي نقاطاً كافية'); return; }
    line(name, pts);
  };
  // A planned route. With an unpaved part, CoMaps has no such road: the whole line is followed instead.
  var plan0 = Guide.setPlan;
  Guide.setPlan = function (plan, silent) {
    if (silent) return;                                         // a route left from last time
    if (Sim.on) return plan0.call(Guide, plan, silent);         // the simulation plays inside the pane
    if ((plan.parts || []).some(function (p) { return p.kind === 'offroad'; })) return line(plan.name, plan.pts);
    DKCar.route(JSON.stringify({ dest: xy(plan.to), stops: (plan.stops || []).filter(function (s) { return s && s.lat != null; }).map(xy) }));
    UI.closeSheet();
  };

  // «تصدير GPX» puts the points and tracks into CoMaps' own places.
  GPX.saveFile = function (name, text) { DKCar.importGpx(name, text); return Promise.resolve(); };
  window.dkSendAll = function () {
    if (!S.waypoints.length && !S.tracks.length) { UI.toast('لا توجد نقاط أو مسارات محفوظة هنا'); return; }
    DKCar.importGpx('ملك الصحراء.gpx', GPX.build({ tracks: S.tracks, waypoints: S.waypoints, name: 'ملك الصحراء' }));
  };
  window.dkBack = function () { if (!UI._openSheet) return false; UI.closeSheet(); return true; };

  // Skip the opening screen: the map behind is already running.
  setTimeout(function () { if (!S.started && !document.getElementById('start-overlay').hidden) Actions.start(); }, 700);
})();
