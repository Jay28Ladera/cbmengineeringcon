/*
 * The notification bell in the top bar (fragments/bell.html).
 *
 * The number on the bell is checked when a page opens, every 90 seconds while the tab is in
 * view, and after each page change. Opening the bell loads its list from /Notifications/panel.
 * Clicking a notification goes to its page and marks it read.
 */
(function () {
  'use strict';

  var POLL_MS = 90000;
  var button = document.getElementById('bellButton');
  if (!button) return;
  var menu = document.getElementById('bellMenu');
  var badge = document.getElementById('bellBadge');
  var dot = document.getElementById('bellDot');
  var timer = null;
  var lastCheck = 0;

  function csrfHeaders(extra) {
    var h = extra || {};
    var c = window.CBM && window.CBM.csrf ? window.CBM.csrf() : null;
    if (c) h[c.header] = c.token;
    return h;
  }

  function show(count, alerts) {
    if (count > 0) {
      badge.textContent = count > 99 ? '99+' : String(count);
      badge.hidden = false;
      dot.hidden = true;
      button.setAttribute('aria-label', 'Notifications, ' + count + ' new');
    } else {
      badge.hidden = true;
      dot.hidden = !alerts;
      button.setAttribute('aria-label', alerts ? 'Notifications, some alerts' : 'Notifications');
    }
  }

  function check() {
    lastCheck = Date.now();
    fetch(button.getAttribute('data-count-url'), { credentials: 'same-origin', headers: { 'Accept': 'application/json' } })
      .then(function (r) { return r.ok && (r.headers.get('Content-Type') || '').indexOf('json') !== -1 ? r.json() : null; })
      .then(function (d) { if (d) show(d.count || 0, !!d.alerts); })
      .catch(function () { /* offline or signed out: try again later */ });
  }

  function schedule() {
    clearInterval(timer);
    timer = setInterval(function () { if (!document.hidden) check(); }, POLL_MS);
  }

  function loadPanel() {
    return fetch(button.getAttribute('data-panel-url'), {
      credentials: 'same-origin',
      headers: { 'Accept': 'text/html', 'X-App-Navigation': 'page' }
    }).then(function (r) {
      if (!r.ok || new URL(r.url).pathname === '/login') throw new Error('not-loaded');
      return r.text();
    }).then(function (html) {
      menu.innerHTML = html;
    }).catch(function () {
      menu.innerHTML = '<div class="bell-empty">The notifications could not be loaded. Please try again.</div>';
    });
  }

  function close() {
    if (window.bootstrap && window.bootstrap.Dropdown) {
      var d = window.bootstrap.Dropdown.getInstance(button);
      if (d) d.hide();
    }
  }

  button.addEventListener('show.bs.dropdown', function () {
    if (!menu.querySelector('.bell-head')) menu.innerHTML = '<div class="bell-loading">Loading…</div>';
    loadPanel().then(check);
  });

  // A notification was clicked: mark it read (its link goes to the page as usual).
  document.addEventListener('click', function (e) {
    var link = e.target.closest ? e.target.closest('a[data-notice]') : null;
    if (link) {
      var id = link.getAttribute('data-notice');
      link.removeAttribute('data-notice');
      link.classList.remove('is-unread');
      fetch('/Notifications/' + encodeURIComponent(id) + '/read', {
        method: 'POST', credentials: 'same-origin', keepalive: true, headers: csrfHeaders()
      }).then(check, function () {});
    }
    if (e.target.closest && e.target.closest('#bellMenu a')) close();
  });

  // "Mark all as read" inside the bell: stay in the bell.
  document.addEventListener('submit', function (e) {
    var form = e.target;
    if (!form.hasAttribute || !form.hasAttribute('data-bell-read-all')) return;
    e.preventDefault();
    fetch(form.action, {
      method: 'POST', credentials: 'same-origin', headers: csrfHeaders({ 'X-Requested-With': 'fetch' })
    }).then(function () { return loadPanel(); }).then(check, function () {});
  }, true);

  document.addEventListener('visibilitychange', function () {
    if (!document.hidden && Date.now() - lastCheck > 30000) check();
  });
  document.addEventListener('app:navigated', function () {
    if (Date.now() - lastCheck > 15000) check();
  });

  check();
  schedule();
})();
