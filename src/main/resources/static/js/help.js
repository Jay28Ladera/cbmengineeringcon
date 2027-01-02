/*
 * The Help page: finds answers while you type, and the "?" button in the top bar.
 * CBM Help, the small chat at the lower right: takes a question and shows the answer from that same page.
 * Both search the answers the portal already gave this person (only those they may see); questions are not sent anywhere.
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

  /** The best answers to a question, best first. page: the Help page, shown or only loaded. */
  function find(page, text) {
    var asked = words(text).filter(function (w) { return SKIP.indexOf(' ' + w + ' ') < 0; }).map(stem), hits = [];
    if (!asked.length) return hits;
    page.querySelectorAll('.hp-item[id]').forEach(function (d) {
      var k = d.cbmWords || (d.cbmWords = {
        title: words(d.querySelector('summary').textContent).map(stem), find: words(d.getAttribute('data-find')).map(stem),
        body: words(d.querySelector('.hp-answer').textContent).map(stem) });
      var score = 0;
      asked.forEach(function (q) { score += Math.max(match(q, k.title) * 5, match(q, k.find) * 4, match(q, k.body)); });
      if (score) hits.push({ d: d, score: score });
    });
    hits.sort(function (a, b) { return b.score - a.score; });
    var top = hits.length ? hits[0].score : 0;
    return hits.filter(function (h) { return h.score >= top * .55 && h.score >= 1; }).slice(0, 8);
  }

  function search(page, text) {
    var groups = page.querySelectorAll('[data-help-group], .hp-about');
    var results = page.querySelector('#helpResults'), none = page.querySelector('#helpNone'), found = page.querySelector('#helpFound');
    var asked = words(text).length > 0;
    groups.forEach(function (g) { g.hidden = asked; });
    results.hidden = none.hidden = true;
    found.textContent = '';
    if (!asked) return;
    var hits = find(page, text);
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
  // ------------------------------------------------------------------ CBM Help, the chat

  var GREET = /^(hi|hello|hey|helo|good (morning|afternoon|evening)|maayong (buntag|udto|hapon|gabii)|kumusta|musta)( (sir|maam|ma am|po|cbm|there))*$/;
  var THANKS = /^(ok |okay |sige )?(thanks|thank you|thank you very much|salamat|daghang salamat|tnx|ty)( (sir|maam|ma am|po|kaayo))*$/;
  var help = { page: null, from: null, at: 0 };

  function el(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text) e.textContent = text; return e; }
  function chat() { return document.getElementById('helpChat'); }

  /** The answers this person may see, loaded from the Help page; again after a while in case their access changed. */
  function load() {
    var from = window.location.pathname;
    if (help.page && help.from === from && Date.now() - help.at < 300000) return Promise.resolve(help.page);
    return fetch(chat().getAttribute('data-help') + '?from=' + encodeURIComponent(from), { credentials: 'same-origin', headers: { 'X-App-Navigation': 'page', 'Accept': 'text/html' } })
      .then(function (r) { return r.text(); })
      .then(function (html) {
        var page = new DOMParser().parseFromString(html, 'text/html').getElementById('helpPage');
        if (!page) throw new Error('no help page');
        help = { page: page, from: from, at: Date.now() };
        return page;
      });
  }

  function say(node, mine) {
    var log = document.getElementById('helpChatLog'), b = el('div', 'hc-msg' + (mine ? ' mine' : ''));
    if (typeof node === 'string') b.textContent = node; else b.appendChild(node);
    log.appendChild(b);
    // A long answer starts at its question, so it is read from the top.
    var last = log.querySelectorAll('.hc-msg.mine'), q = last[last.length - 1];
    log.scrollTop = q ? q.offsetTop - 12 : 0;
    return b;
  }
  function choices(title, list) {
    if (!list.length) return null;
    var w = el('div', 'hc-more');
    w.appendChild(el('p', '', title));
    list.forEach(function (c) { var b = el('button', 'hc-chip', c.text); b.type = 'button'; b.setAttribute('data-answer', c.id); w.appendChild(b); });
    return w;
  }
  function title(d) { return d.querySelector('summary').textContent.trim(); }

  function answer(d, others) {
    var box = el('div');
    box.appendChild(el('h3', '', title(d)));
    box.appendChild(document.importNode(d.querySelector('.hp-answer'), true));
    var more = choices('Related questions', others.map(function (o) { return { id: o.id, text: title(o) }; }));
    if (more) box.appendChild(more);
    say(box);
  }
  function unknown() {
    var c = chat(), box = el('div'), row = el('div', 'hc-row');
    box.appendChild(el('p', '', 'I don\'t have an answer for that. Try other words, or ask someone.'));
    [['Ask in Messages', 'data-messages'], ['Report a problem', 'data-report']].forEach(function (x) {
      var a = el('a', 'btn btn-sm btn-outline', x[0]); a.href = c.getAttribute(x[1]); row.appendChild(a); });
    box.appendChild(row);
    say(box);
  }
  function failed() { say('The answers could not be loaded. Check your connection, or refresh the page and sign in again.'); }

  function ask(text) {
    say(text, true);
    var plain = words(text).join(' ');
    if (GREET.test(plain)) { say('Hello! What do you need help with?'); return; }
    if (THANKS.test(plain)) { say('You\'re welcome!'); return; }
    load().then(function (page) {
      var hits = find(page, text);
      if (!hits.length) unknown(); else answer(hits[0].d, hits.slice(1, 4).map(function (h) { return h.d; }));
    }).catch(failed);
  }

  function welcome() {
    var log = document.getElementById('helpChatLog');
    if (log.querySelector('.mine')) return; // a conversation is going on: leave it
    load().then(function (page) {
      if (log.querySelector('.mine')) return;
      log.textContent = '';
      var box = el('div');
      box.appendChild(el('p', '', 'Hi! Ask me how to do something in the portal. My answers come from the portal\'s own guide.'));
      var about = [].map.call(page.querySelectorAll('.hp-about [data-help-open]'), function (a) { return { id: a.getAttribute('data-help-open'), text: a.textContent.trim() }; });
      var first = about.length ? about : [].slice.call(page.querySelectorAll('.hp-item[id]'), 0, 3).map(function (d) { return { id: d.id, text: title(d) }; });
      var list = choices(about.length ? 'About this page' : 'Common questions', first.slice(0, 4));
      if (list) box.appendChild(list);
      say(box);
    }).catch(function () { if (!log.childNodes.length) failed(); });
  }

  function toggle(show) {
    var c = chat(), fab = document.getElementById('helpFab');
    c.hidden = !show;
    fab.setAttribute('aria-expanded', show);
    if (!show) { fab.focus(); return; }
    welcome();
    document.getElementById(window.innerWidth > 576 ? 'helpChatInput' : 'helpChatClose').focus(); // on a phone the keyboard would hide the suggestions
  }

  document.addEventListener('click', function (e) {
    var t = e.target.closest ? e.target : null, c = chat();
    if (!t || !c) return;
    if (t.closest('#helpFab')) {
      if (e.ctrlKey || e.metaKey || e.shiftKey) return; // opens the Help page in a new tab
      e.preventDefault(); toggle(c.hidden); return;
    }
    if (t.closest('#helpChatClose')) { toggle(false); return; }
    var chip = t.closest('#helpChat [data-answer]');
    if (chip) {
      say(chip.textContent, true);
      load().then(function (page) { var d = page.querySelector('[id="' + chip.getAttribute('data-answer') + '"]'); if (d) answer(d, []); else unknown(); }).catch(failed);
      return;
    }
    // Make room when a link of the chat opens a page on a phone, and for the message window.
    if (!c.hidden && (t.closest('.cw-launcher, .cw-head, #chatButton') || (t.closest('#helpChat a[href]') && window.innerWidth <= 576))) { c.hidden = true; document.getElementById('helpFab').setAttribute('aria-expanded', 'false'); }
  }, true);
  document.addEventListener('submit', function (e) {
    if (e.target.id !== 'helpChatForm') return;
    e.preventDefault(); e.stopPropagation();
    var i = document.getElementById('helpChatInput'), text = i.value.trim();
    i.value = '';
    if (text) ask(text);
    if (window.innerWidth > 576) i.focus(); else i.blur();
  }, true);
  document.addEventListener('keydown', function (e) {
    var c = chat();
    if (e.key === 'Escape' && c && !c.hidden && c.contains(document.activeElement)) { e.stopPropagation(); toggle(false); }
  }, true);

  document.addEventListener('app:navigated', ready);
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', ready); else ready();
})();
