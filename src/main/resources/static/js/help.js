/*
 * The Help page: finds answers while you type, and the "?" button in the top bar.
 * Every answer is already on the page (only those the person may see), so nothing is sent anywhere.
 */
(function () {
  'use strict';

  // Words that say nothing about the topic, in English and Bisaya.
  var SKIP = ' a an the i me my we our you your it its is are am be was do does did to of in on at for from with by and or if this that there here how what where when why who which can could should will would please sir maam ma am '
    + 'unsaon unsa unsay asa kinsa nganong ngano kanus a kanusa ang ug og nga sa si ni kay ko ka siya cya sila kami ta mi man ba kaha pag mag mo ma na pa ra lang kani kana kanang ani ana diri didto naa pwede puydi maka ako akong imo imong iya iyang ilang atong kung kon tani po ';
  // Different words for the same thing. The first one is the word used in the answers.
  var SAME = [
    ['delete', 'remove', 'erase', 'papas', 'papason', 'tangtang', 'tangtangon', 'madelete', 'idelete'],
    ['edit', 'change', 'correct', 'fix', 'update', 'usab', 'usbon', 'ilis', 'ilisan', 'maedit', 'iedit'],
    ['payroll', 'salary', 'sweldo', 'suweldo', 'wage', 'wages'],
    ['add', 'new', 'dugang', 'dugangan'],
    ['make', 'create', 'himo', 'buhat'],
    ['pay', 'payment', 'bayad', 'bayaran'],
    ['leave', 'vacation', 'absent', 'bakasyon'],
    ['signature', 'pirma', 'sign'],
    ['receipt', 'resibo'],
    ['quotation', 'quote', 'quotes'],
    ['employee', 'staff', 'empleyado', 'worker', 'trabahante'],
    ['vehicle', 'car', 'truck', 'sakyanan'],
    ['price', 'presyo'],
    ['material', 'materyales', 'item'],
    ['overtime', 'ot'],
    ['approve', 'approval', 'approver', 'aprobahan']
  ];
  var ALIAS = {};
  SAME.forEach(function (s) { s.forEach(function (w) { ALIAS[w] = s[0]; }); });

  function words(text) {
    return (text || '').toLowerCase().replace(/[^a-z0-9ñ]+/g, ' ').trim().split(' ').filter(Boolean);
  }
  function stem(w) {
    if (ALIAS[w]) return ALIAS[w];
    var s = w.length > 4 ? w.replace(/(ies)$/, 'y').replace(/(sses)$/, 'ss').replace(/([^s])s$/, '$1') : w;
    return ALIAS[s] || s;
  }
  function near(a, b) { // one letter wrong, missing, extra or swapped
    if (a.length < 5 || Math.abs(a.length - b.length) > 1) return false;
    var i = 0; while (i < a.length && a[i] === b[i]) i++;
    var x = a.slice(i), y = b.slice(i);
    return x.slice(1) === y.slice(1) || x === y.slice(1) || x.slice(1) === y || (x[0] === y[1] && x[1] === y[0] && x.slice(2) === y.slice(2));
  }
  function match(q, list) {
    var best = 0;
    for (var i = 0; i < list.length; i++) {
      if (list[i] === q) return 1;
      if (q.length > 2 && list[i].indexOf(q) === 0) best = Math.max(best, .8);
      else if (near(q, list[i])) best = Math.max(best, .6);
    }
    return best;
  }

  function search(page, text) {
    var groups = page.querySelectorAll('[data-help-group], .hp-about');
    var results = page.querySelector('#helpResults'), none = page.querySelector('#helpNone'), found = page.querySelector('#helpFound');
    var all = words(text), asked = all.filter(function (w) { return SKIP.indexOf(' ' + w + ' ') < 0; }).map(stem);
    var on = asked.length > 0;
    groups.forEach(function (g) { g.hidden = on || all.length > 0; });
    results.hidden = none.hidden = true;
    found.textContent = '';
    if (!all.length) return;
    var hits = [];
    if (on) page.querySelectorAll('.hp-item[id]').forEach(function (d) {
      var k = d.cbmWords || (d.cbmWords = {
        title: words(d.querySelector('summary').textContent).map(stem), find: words(d.getAttribute('data-find')).map(stem),
        body: words(d.querySelector('.hp-answer').textContent).map(stem) });
      var score = 0, got = 0;
      asked.forEach(function (q) {
        var s = Math.max(match(q, k.title) * 5, match(q, k.find) * 4, match(q, k.body));
        if (s) got++;
        score += s;
      });
      if (got) hits.push({ d: d, got: got, score: score });
    });
    // Answers with every word come first; those with fewer words only when they are still close.
    hits.sort(function (a, b) { return b.score - a.score; });
    var top = hits.length ? hits[0].score : 0;
    hits = hits.filter(function (h) { return h.score >= top * .55 && h.score >= 1; }).slice(0, 8);
    if (!hits.length) { none.hidden = false; return; }
    results.hidden = false;
    page.querySelector('#helpCount').textContent = hits.length === 1 ? '1 answer' : hits.length + ' answers';
    hits.forEach(function (h, i) {
      var copy = h.d.cloneNode(true);
      copy.removeAttribute('id');
      copy.open = i === 0;
      found.appendChild(copy);
    });
  }

  document.addEventListener('input', function (e) {
    if (e.target.id === 'helpSearch') search(document.getElementById('helpPage'), e.target.value);
  });

  function open(id) {
    var d = document.getElementById(id);
    if (!d || !d.classList.contains('hp-item')) return false;
    d.open = true;
    d.scrollIntoView({ block: 'start' });
    d.querySelector('summary').focus({ preventScroll: true });
    return true;
  }
  document.addEventListener('click', function (e) {
    var a = e.target.closest && e.target.closest('[data-help-open]');
    if (a && open(a.getAttribute('data-help-open'))) e.preventDefault();
  }, true);

  // The "?" button opens Help with the answers about the page you are on.
  function ready() {
    var b = document.getElementById('helpButton');
    if (b) {
      var base = b.getAttribute('data-help'), here = window.location.pathname;
      b.href = here === base ? base : base + '?from=' + encodeURIComponent(here);
    }
    if (document.getElementById('helpPage') && window.location.hash) open(window.location.hash.slice(1));
  }
  document.addEventListener('app:navigated', ready);
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', ready); else ready();
})();
