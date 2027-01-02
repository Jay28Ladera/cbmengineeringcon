/*
 * My HR: the person's own pay, behind their PIN (service/PayPinService).
 *  - <main|div data-pay-seconds="300"> hides the amounts on the page when the time is up. The server stops sending them then too.
 *  - <input data-pin> takes six digits only; with data-pin-send the form goes as soon as the sixth is typed.
 */
(function () {
  'use strict';
  var timer = null, until = 0;

  function hide() {
    clearInterval(timer); timer = null;
    document.querySelectorAll('[data-pay]').forEach(function (e) { e.textContent = '••••••'; });
    document.querySelectorAll('[data-pay-open]').forEach(function (e) { e.hidden = true; });
    document.querySelectorAll('[data-pay-hidden]').forEach(function (e) { e.hidden = false; });
  }
  function tick() {
    if (!document.querySelector('[data-pay-seconds]')) { clearInterval(timer); timer = null; return; }
    if (Date.now() >= until) hide();
  }
  function init() {
    var e = document.querySelector('[data-pay-seconds]');
    clearInterval(timer); timer = null;
    if (!e || !(+e.getAttribute('data-pay-seconds') > 0)) return;
    until = Date.now() + e.getAttribute('data-pay-seconds') * 1000;
    timer = setInterval(tick, 1000);
  }
  document.addEventListener('visibilitychange', function () { if (timer) tick(); });
  document.addEventListener('input', function (ev) {
    var i = ev.target;
    if (!i.matches || !i.matches('[data-pin]')) return;
    var v = i.value.replace(/\D/g, '').slice(0, 6);
    if (v !== i.value) i.value = v;
    if (v.length === 6 && i.hasAttribute('data-pin-send') && i.form.requestSubmit) i.form.requestSubmit(i.form.querySelector('.btn-primary'));
  });
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
  document.addEventListener('app:navigated', init);
})();
