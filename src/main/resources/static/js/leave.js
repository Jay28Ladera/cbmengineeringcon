/*
 * Leave dates that need a second look turn red: filed later than the leave type asks for, or more days than the employee
 * has left. The form can still be sent; whoever approves it decides.
 *
 *   <form data-leave-check data-leave='{"today":…,"rules":…,"left":…}'>  with kind, startDate, endDate, halfDay and [data-leave-note]
 *   <form data-request-form>  the public request form: looks the employee up by company ID, then shows the rest
 */
(function () {
  'use strict';
  if (window.cbmLeave) return;
  window.cbmLeave = true;

  function day(s) { var p = (s || '').split('-'); return p.length === 3 && +p[0] > 1999 ? new Date(Date.UTC(+p[0], p[1] - 1, +p[2])) : null; }
  function iso(d) { return d.toISOString().slice(0, 10); }
  function show(d) { return d.toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric', timeZone: 'UTC' }); }
  function days(n) { return n + (n === 1 ? ' day' : ' days'); }
  function info(form) { try { return JSON.parse(form.dataset.leave || '{}'); } catch (e) { return {}; } }

  function count(from, to, i, half) {
    var n = 0, off = i.holidays || [];
    for (var d = new Date(from); d <= to && n < 400; d.setUTCDate(d.getUTCDate() + 1)) {
      var w = d.getUTCDay();
      if (w === 0 || (w === 6 && i.fiveDay) || off.indexOf(iso(d)) >= 0) continue;
      n++;
    }
    return half && n === 1 ? 0.5 : n;
  }

  function check(form) {
    var i = info(form), f = form.elements, note = form.querySelector('[data-leave-note]');
    if (!f.kind || !f.startDate || !note) return;
    var from = day(f.startDate.value), to = day(f.endDate.value) || from, rule = (i.rules || {})[f.kind.value] || {}, msg = [], late = false, over = false;
    if (from && i.today && rule.notice > 0) {
      var first = day(i.today); first.setUTCDate(first.getUTCDate() + rule.notice);
      if (from < first) { late = true; msg.push(rule.label + ' should be filed ' + days(rule.notice) + ' ahead (' + show(first) + ' or later).'); }
    }
    var all = from && (i.left || {})[from.getUTCFullYear()], b = all && all[f.kind.value];
    if (b && to >= from) {
      var n = count(from, to, i, f.halfDay && f.halfDay.checked), free = b.left - b.pending;
      if (n > free) { over = true; msg.push('This is ' + days(n) + ', but only ' + days(Math.max(0, free)) + ' left in ' + from.getUTCFullYear() + (b.pending > 0 ? ', counting leave still waiting for approval.' : '.')); }
    }
    f.startDate.classList.toggle('is-invalid', late || over);
    f.endDate.classList.toggle('is-invalid', over || (late && !!f.endDate.value));
    note.hidden = !msg.length;
    note.textContent = msg.length ? msg.join(' ') + ' You can still send it. The approver decides.' : '';
  }

  // ---------------------------------------------------------------- the public request form
  function type(form) { var t = form.querySelector('[name=type]:checked'); return t ? t.value : 'LEAVE'; }
  function parts(form) {
    var t = type(form), ready = !!form.dataset.found;
    form.querySelectorAll('[data-for]').forEach(function (el) {
      var on = ready && el.dataset.for.split(' ').indexOf(t) >= 0;
      el.hidden = !on;
      el.querySelectorAll('input,select,textarea').forEach(function (x) { x.disabled = !on; });
    });
    form.querySelector('[data-ready]').hidden = !ready;
    form.querySelector('[type=submit]').textContent = t === 'LEAVE' ? 'File leave' : t === 'OVERTIME' ? 'File overtime' : t === 'LOAN' ? 'Ask for the loan' : 'Ask for the cash advance';
    per(form); check(form);
  }
  function per(form) {
    var out = form.querySelector('[data-per]'), box = form.elements.cutoffs, a = parseFloat(form.elements.amount.value), n = parseInt(box.value, 10), many = n > 48, m = n / 2;
    box.setCustomValidity(many ? 'This is how many times you will pay, not pesos. The most is 48.' : '');
    out.classList.toggle('is-bad', many);
    out.textContent = type(form) !== 'LOAN' || !(n > 0) ? '' : many ? 'You typed ' + n + ' payments. Type how many times you will pay, for example 10. The amount of each payment is worked out for you.'
      : !(a > 0) ? '' : peso(a) + ' ÷ ' + n + (n === 1 ? ' payment' : ' payments') + ' = ' + peso(Math.ceil(a * 100 / n) / 100) + ' every cut-off, for about ' + (n === 1 ? 'half a month' : m + (m === 1 ? ' month' : ' months')) + '.';
  }
  function peso(v) { return '₱' + v.toLocaleString('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 2 }); }
  function tile(b, label, year) {
    var d = document.createElement('div'), n = document.createElement('b'), t = document.createElement('span');
    d.className = 'leave-tile' + (b.left - b.pending <= 0 ? ' is-out' : '');
    n.textContent = b.left + ' of ' + b.credits;
    t.textContent = label + ' left in ' + year + (b.pending > 0 ? ' (' + b.pending + ' waiting)' : '');
    d.append(n, t);
    return d;
  }
  function forget(form) {
    delete form.dataset.found; form.dataset.leave = '{}';
    form.querySelector('[data-who]').hidden = true;
    parts(form);
  }
  function find(form) {
    var no = form.elements.employeeNo.value.trim(), msg = form.querySelector('[data-find-error]'), btn = form.querySelector('[data-find]');
    msg.hidden = true;
    if (!no) { form.elements.employeeNo.focus(); return; }
    btn.disabled = true;
    fetch(form.dataset.lookup + '?no=' + encodeURIComponent(no), { headers: { Accept: 'application/json' } })
      .then(function (r) { return r.json(); })
      .then(function (e) {
        if (form.elements.employeeNo.value.trim() !== no) return;
        if (e.error) { forget(form); msg.textContent = e.error; msg.hidden = false; return; }
        form.dataset.leave = JSON.stringify(e); form.dataset.found = '1';
        form.querySelector('[data-name]').textContent = e.name;
        form.querySelector('[data-job]').textContent = [e.position, e.department].filter(Boolean).join(' · ');
        var tiles = form.querySelector('[data-tiles]'), year = e.today.slice(0, 4);
        tiles.textContent = '';
        // in December, next year's days are shown too: that is what most new requests use
        Object.keys(e.left).filter(function (y) { return y === year || e.today.slice(5, 7) === '12'; }).forEach(function (y) {
          Object.keys(e.left[y]).forEach(function (k) { tiles.append(tile(e.left[y][k], e.rules[k].label, y)); });
        });
        form.querySelector('[data-who]').hidden = false;
        parts(form);
      })
      .catch(function () { msg.textContent = 'Could not look up the ID. Check your connection and try again.'; msg.hidden = false; })
      .finally(function () { btn.disabled = false; });
  }

  document.addEventListener('input', function (e) {
    var form = e.target.form; if (!form) return;
    if (form.matches('[data-leave-check]')) check(form);
    if (form.matches('[data-request-form]')) {
      if (e.target.name === 'employeeNo' && form.dataset.found) forget(form);
      if (e.target.name === 'type') parts(form);
      per(form);
    }
  });
  document.addEventListener('change', function (e) { var form = e.target.form; if (form && form.matches('[data-leave-check]')) check(form); });
  document.addEventListener('click', function (e) { var b = e.target.closest && e.target.closest('[data-find]'); if (b) find(b.form); });
  document.addEventListener('keydown', function (e) {
    if (e.key === 'Enter' && e.target.name === 'employeeNo' && e.target.form && e.target.form.matches('[data-request-form]')) { e.preventDefault(); find(e.target.form); }
  });
  function start() { document.querySelectorAll('[data-request-form]').forEach(function (f) { parts(f); if (f.elements.employeeNo.value.trim()) find(f); }); }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', start); else start();
}());
