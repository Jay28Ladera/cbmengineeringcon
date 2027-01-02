/*
 * Announcements. Loaded once on every signed-in page.
 *
 * 1. The pop-up. When a page opens (so right after signing in) it asks GET /announcements/feed for the
 *    announcements this person has not pressed "Okay" on, and shows them one by one above everything else.
 *    Someone who keeps the portal open gets a new one on the next page they go to, or on coming back to the tab.
 *    It closes only with "Okay", which POSTs /announcements/{id}/ok: who pressed it and when is kept.
 *    CBM.showAnnouncements(items, { preview: true }) shows one without recording anything.
 *
 * 2. The page where administrators post them (Admin › Announcements).
 */
(function () {
  'use strict';

  var CHECK_AGAIN = 60000;   // at most one check a minute while moving between pages
  var busy = false, lastCheck = 0;

  function headers() {
    var h = { 'X-Requested-With': 'XMLHttpRequest', 'Accept': 'application/json' };
    var csrf = window.CBM && window.CBM.csrf ? window.CBM.csrf() : null;
    if (csrf) h[csrf.header] = csrf.token;
    return h;
  }

  function record(item) {
    return fetch('/announcements/' + encodeURIComponent(item.id) + '/ok?revision=' + encodeURIComponent(item.revision || 0), {
      method: 'POST', credentials: 'same-origin', headers: headers()
    }).then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); });
  }

  /**
   * The poster's own HTML and CSS, in a frame of its own: its styles cannot touch the portal, and scripts and
   * forms do not run (no allow-scripts in the sandbox, and the policy below). Links open in a new tab.
   */
  var FRAME_TOP = '<!DOCTYPE html><meta charset="utf-8">' +
    '<meta http-equiv="Content-Security-Policy" content="default-src \'none\'; style-src \'unsafe-inline\' https:; img-src \'self\' https: data:; font-src https: data:; media-src https: data:">' +
    '<meta name="viewport" content="width=device-width, initial-scale=1"><base target="_blank">' +
    '<style>body{margin:16px 22px;font:16px/1.6 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;color:#142033;overflow-wrap:break-word}img,svg,video{max-width:100%}</style>';
  var FRAME_START = 420;

  function codeFrame(code) {
    var f = document.createElement('iframe');
    f.title = 'Announcement';
    f.setAttribute('sandbox', 'allow-same-origin allow-popups allow-popups-to-escape-sandbox');   // same-origin only so its height can be read
    f.style.height = FRAME_START + 'px';
    f.addEventListener('load', function () { measure(f); });
    f.srcdoc = FRAME_TOP + code;
    setTimeout(function () { measure(f); }, 400);   // a slow picture should not hold it back
    return f;
  }
  /** As tall as what is in it. A design made for a full screen (100vh) gets the starting height. */
  function measure(f) {
    var doc = f.contentDocument, root = doc && doc.documentElement;
    if (!root || !doc.body || !doc.body.childNodes.length) return;
    f.style.height = FRAME_START + 'px';
    var h = Math.ceil(root.getBoundingClientRect().height);
    f.style.height = (h >= 40 ? h : Math.max(FRAME_START, root.scrollHeight)) + 'px';
  }

  /** Shows the items one after another. */
  function show(items, opts) {
    opts = opts || {};
    if (!items || !items.length || (busy && !opts.preview)) return;
    if (!opts.preview) busy = true;

    var i = 0, finished = false;
    var overlay = document.createElement('dialog');       // a dialog, so it is above any other open dialog
    overlay.className = 'ann-overlay';
    overlay.setAttribute('aria-labelledby', 'annTitle');
    overlay.innerHTML =
      '<div class="ann-card">' +
      (opts.preview ? '<span class="ann-preview-tag">Preview</span>' : '') +
      '<div class="ann-top"><div class="ann-badge" aria-hidden="true"><i class="bi bi-megaphone-fill"></i></div>' +
      '<div class="ann-heading"><h2 class="ann-title" id="annTitle"></h2><div class="ann-sub"></div></div>' +
      '<div class="ann-count" hidden></div></div>' +
      '<div class="ann-scroll"><img class="ann-img" alt="Picture of the announcement" hidden><div class="ann-body"></div><div class="ann-code"></div></div>' +
      '<div class="ann-foot"><span class="ann-hint" aria-live="polite"></span>' +
      '<button type="button" class="ann-ok"><i class="bi bi-check2-circle"></i><span>Okay</span></button></div></div>';
    document.body.appendChild(overlay);
    document.documentElement.classList.add('ann-lock');

    var find = function (s) { return overlay.querySelector(s); };
    var card = find('.ann-card'), okBtn = find('.ann-ok'), okText = find('.ann-ok span'), hint = find('.ann-hint'), img = find('.ann-img'), frame = null;

    function render() {
      var it = items[i];
      find('.ann-sub').textContent = [it.from ? 'From ' + it.from : '', it.posted ? (it.updated ? 'Updated ' : 'Posted ') + it.posted : ''].filter(Boolean).join(' · ');
      find('.ann-count').hidden = items.length < 2;
      find('.ann-count').textContent = (i + 1) + ' of ' + items.length;
      find('.ann-title').textContent = it.title || '';
      if (it.imageUrl) { img.src = it.imageUrl; img.hidden = false; } else { img.removeAttribute('src'); img.hidden = true; }
      // cleaned to an allow-list on the server when it was saved; an empty line alone takes no room
      var body = find('.ann-body');
      body.innerHTML = it.bodyHtml || '';
      if (!body.textContent.trim() && !body.querySelector('hr')) body.innerHTML = '';
      frame = it.codeHtml ? codeFrame(it.codeHtml) : null;
      find('.ann-code').textContent = '';
      card.classList.toggle('coded', !!frame);
      if (frame) find('.ann-code').appendChild(frame);
      fit();
      find('.ann-scroll').scrollTop = 0;
      okText.textContent = i < items.length - 1 ? 'Okay, next' : 'Okay';
      hint.className = 'ann-hint';
      hint.textContent = opts.preview ? 'This is how people will see it. Nothing is recorded.' : 'Please read this, then press Okay.';
      okBtn.disabled = false;
      okBtn.focus({ preventScroll: true });
    }

    /** As wide as the picture can be while all of it still fits on the screen, with room for some text under it. */
    function fit() {
      if (img.hidden || !img.naturalWidth) { if (img.hidden) card.style.removeProperty('--ann-w'); return; }
      var others = find('.ann-top').offsetHeight + find('.ann-foot').offsetHeight + 26 + Math.min(find('.ann-body').offsetHeight + find('.ann-code').offsetHeight, window.innerHeight * 0.35);
      var width = (window.innerHeight - others) * img.naturalWidth / img.naturalHeight;
      card.style.setProperty('--ann-w', Math.round(Math.max(460, Math.min(1000, width))) + 'px');
    }
    img.addEventListener('load', fit);
    function resized() { fit(); if (frame) measure(frame); }
    window.addEventListener('resize', resized);

    function close() {
      finished = true;
      window.removeEventListener('resize', resized);
      overlay.classList.remove('in');
      setTimeout(function () {
        if (overlay.open) overlay.close();
        overlay.remove();
        if (!document.querySelector('.ann-overlay')) document.documentElement.classList.remove('ann-lock');
        if (!opts.preview) busy = false;
      }, 260);
    }

    function next() {
      i++;
      if (i >= items.length) { close(); return; }
      card.classList.remove('swap'); void card.offsetWidth; card.classList.add('swap');
      setTimeout(render, 170);
    }

    okBtn.addEventListener('click', function () {
      if (okBtn.disabled) return;
      okBtn.disabled = true;
      if (opts.preview) { next(); return; }
      okText.textContent = 'Saving…';
      record(items[i]).then(next, function () {
        okBtn.disabled = false;
        okText.textContent = 'Try again';
        hint.className = 'ann-hint ann-err';
        hint.textContent = 'Could not save your Okay. Check the connection and press it again.';
      });
    });
    img.addEventListener('click', function () { if (img.src) window.open(img.src, '_blank', 'noopener'); });

    // Only "Okay" closes it: a click outside or Escape just nudges the card.
    function nudge() { card.classList.remove('nudge'); void card.offsetWidth; card.classList.add('nudge'); okBtn.focus({ preventScroll: true }); }
    overlay.addEventListener('mousedown', function (e) { if (e.target === overlay) { e.preventDefault(); nudge(); } });
    overlay.addEventListener('keydown', function (e) { if (e.key === 'Escape') { e.preventDefault(); e.stopPropagation(); nudge(); } });
    overlay.addEventListener('cancel', function (e) { e.preventDefault(); nudge(); });
    overlay.addEventListener('close', function () { if (!finished) overlay.showModal(); });   // a browser may close it anyway

    overlay.showModal();
    render();
    // With a picture, wait for it a moment so the card opens in its final size.
    var opened = false, open = function () { if (!opened) { opened = true; requestAnimationFrame(function () { overlay.classList.add('in'); }); } };
    if (img.hidden || img.complete) open();
    else { img.addEventListener('load', open); img.addEventListener('error', open); setTimeout(open, 1500); }
  }

  function check() {
    if (window.top !== window.self || busy || !document.getElementById('sidebar')) return;
    lastCheck = Date.now();
    fetch('/announcements/feed', { credentials: 'same-origin', headers: headers() })
      .then(function (r) { return r.ok && !r.redirected ? r.json() : { items: [] }; })
      .then(function (d) { if (d && d.items) show(d.items); })
      .catch(function () { /* offline: the next page asks again */ });
  }
  function checkAgain() { if (!document.hidden && Date.now() - lastCheck > CHECK_AGAIN) check(); }

  window.CBM = window.CBM || {};
  window.CBM.showAnnouncements = show;
  check();
  document.addEventListener('app:navigated', checkAgain);
  document.addEventListener('visibilitychange', checkAgain);

  // =====================================================================
  // Posting page
  // =====================================================================
  var BASE = '/Admin/Announcements';
  var $ = function (id) { return document.getElementById(id); };
  var photoBlob = null, photoUrl = '', removeImage = false, savedRange = null;
  var people = null, tab = 'okayed', respId = null;

  function answer(r) {
    return r.json().catch(function () { return {}; }).then(function (d) {
      if (!r.ok || d.error) throw new Error(d.error || 'Something went wrong (' + r.status + '). Please try again.');
      return d;
    });
  }
  function get(url) { return fetch(url, { credentials: 'same-origin', headers: headers() }).then(answer); }
  function post(url, body) { return fetch(url, { method: 'POST', credentials: 'same-origin', headers: headers(), body: body }).then(answer); }
  function reload() { window.location.reload(); }
  function fail(e) { var m = $('anPageMsg'); m.textContent = e.message; m.hidden = false; m.scrollIntoView({ block: 'nearest' }); }

  // ---------- Formatting toolbar ----------
  function saveRange() {
    var sel = window.getSelection(), area = $('anBody');
    if (area && sel.rangeCount && area.contains(sel.anchorNode)) savedRange = sel.getRangeAt(0).cloneRange();
  }
  function exec(cmd, value) {
    $('anBody').focus();
    if (savedRange) { var sel = window.getSelection(); sel.removeAllRanges(); sel.addRange(savedRange); }
    document.execCommand('styleWithCSS', false, cmd === 'foreColor' || cmd === 'hiliteColor');
    document.execCommand(cmd, false, value == null ? null : value);
    saveRange(); refreshTools();
  }
  function refreshTools() {
    document.querySelectorAll('#anTools [data-cmd]').forEach(function (b) {
      var c = b.getAttribute('data-cmd');
      if (/^(bold|italic|underline|strikeThrough|insert(Un)?[oO]rderedList|justify\w+)$/.test(c)) b.classList.toggle('on', document.queryCommandState(c));
    });
  }
  document.addEventListener('selectionchange', function () {
    var d = $('anDialog'), sel = window.getSelection();
    if (d && d.open && sel.rangeCount && $('anBody').contains(sel.anchorNode)) { saveRange(); refreshTools(); }
  });

  var COLORS = {
    foreColor: ['#142033', '#6b7a8f', '#c8151d', '#e85d04', '#f4a100', '#17803d', '#0077b6', '#1d5fbf', '#5b3fb0', '#c9184a', '#8d6e63', '#ffffff'],
    hiliteColor: ['#fff3a3', '#ffe066', '#ffd6a5', '#ffc6c6', '#caffbf', '#b9fbc0', '#9bf6ff', '#bde0fe', '#d0c4f7', '#ffc6ff', '#e9ecef', '#ffffff']
  };
  function closeSwatches(but) { document.querySelectorAll('.an-swatch-wrap.open').forEach(function (o) { if (o !== but) o.classList.remove('open'); }); }
  function buildSwatches(wrap) {
    var cmd = wrap.getAttribute('data-color'), box = wrap.querySelector('.an-swatches');
    function add(text, color, value) {
      var b = document.createElement('button');
      b.type = 'button'; b.title = text;
      if (color) b.style.background = color; else { b.className = 'an-none'; b.textContent = text; }
      b.addEventListener('click', function () { exec(cmd, value); if (color) wrap.querySelector('.an-color-ico b').style.background = color; wrap.classList.remove('open'); });
      box.appendChild(b);
    }
    COLORS[cmd].forEach(function (c) { add(c, c, c); });
    if (cmd === 'foreColor') add('Default color', null, '#142033'); else add('No highlight', null, 'transparent');
    wrap.querySelector('.an-swatch-btn').addEventListener('click', function () { saveRange(); closeSwatches(wrap); wrap.classList.toggle('open'); });
  }

  // ---------- Picture (made smaller here, so a phone photo uploads quickly) ----------
  function shrink(file) {
    return new Promise(function (resolve, reject) {
      var image = new Image(), url = URL.createObjectURL(file);
      image.onload = function () {
        var k = Math.min(1, 1600 / Math.max(image.naturalWidth, image.naturalHeight)), c = document.createElement('canvas');
        c.width = Math.round(image.naturalWidth * k); c.height = Math.round(image.naturalHeight * k);
        var ctx = c.getContext('2d');
        ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, c.width, c.height); ctx.drawImage(image, 0, 0, c.width, c.height);
        URL.revokeObjectURL(url);
        c.toBlob(function (b) { if (b) resolve(b); else reject(new Error('The picture could not be read.')); }, 'image/jpeg', 0.86);
      };
      image.onerror = function () { URL.revokeObjectURL(url); reject(new Error('That file is not a picture the browser can read. Use JPG or PNG.')); };
      image.src = url;
    });
  }
  function showPicture(url) {
    photoUrl = url || '';
    $('anPicPreview').hidden = $('anPicRemove').hidden = !url;
    if (url) $('anPicPreview').src = url; else $('anPicPreview').removeAttribute('src');
    $('anPicLabel').textContent = url ? 'Change picture' : 'Add picture';
  }

  // ---------- Own HTML and CSS ----------
  var SAMPLE = [
    '<style>',
    '  body { margin: 0; }',
    '  .box { position: relative; overflow: hidden; padding: 56px 24px; text-align: center; color: #fff;',
    '         background: linear-gradient(120deg, #0b1524, #1d3f73, #c8151d); background-size: 300% 300%;',
    '         animation: move 8s ease infinite; }',
    '  .box h1 { margin: 0 0 10px; font-size: 2.2rem; line-height: 1.2; animation: pop .9s ease both; }',
    '  .box p  { margin: 0; font-size: 1.1rem; animation: pop .9s .4s ease both; }',
    '  .star   { position: absolute; top: -40px; font-size: 1.5rem; animation: fall 5s linear infinite; }',
    '  @keyframes move { 50% { background-position: 100% 50%; } }',
    '  @keyframes pop  { from { opacity: 0; transform: translateY(24px) scale(.9); } }',
    '  @keyframes fall { to { transform: translateY(420px) rotate(360deg); } }',
    '</style>',
    '',
    '<div class="box">',
    '  <span class="star" style="left:10%">✨</span>',
    '  <span class="star" style="left:35%; animation-delay:1.5s">🎉</span>',
    '  <span class="star" style="left:62%; animation-delay:3s">✨</span>',
    '  <span class="star" style="left:86%; animation-delay:.8s">🎊</span>',
    '  <h1>Write your heading here</h1>',
    '  <p>Write your message here.</p>',
    '</div>'
  ].join('\n');
  function coding() { return !$('anCode').hidden; }
  function setCoding(on) {
    $('anCode').hidden = !on; $('anBody').hidden = on;
    document.querySelector('.an-editor').classList.toggle('coding', on);
    $('anCodeBtn').classList.toggle('on', on);
    $('anCodeBtn').setAttribute('aria-pressed', on);
    codeNote();
  }
  function codeNote() {
    var on = coding(), code = $('anCode').value, note = $('anCodeNote');
    $('anCodeSample').hidden = !on || !!code.trim();
    note.hidden = !on && !code.trim();
    note.textContent = !on ? 'Your code is not used while Code is off. Turn it on to post the code.'
      : /<script|\son\w+\s*=/i.test(code) ? 'Scripts do not run here and are removed when you post. CSS animations work.'
      : 'HTML and CSS only. This is shown instead of the normal message. Press Preview to see it.';
  }
  function codeText() { return coding() ? $('anCode').value.trim() : ''; }

  // ---------- Editor ----------
  function chosen() { return document.querySelector('input[name="anAud"]:checked').value === 'some'; }
  function fill(d) {
    d = d || {};
    $('anId').value = d.id || '';
    $('anDialogTitle').textContent = d.id ? 'Edit announcement' : 'New announcement';
    $('anSave').querySelector('span').textContent = d.id ? 'Save changes' : 'Post';
    $('anSave').disabled = false;
    $('anTitle').value = d.title || '';
    $('anFrom').value = d.from || '';
    $('anBody').innerHTML = d.bodyHtml || '';
    $('anCode').value = d.codeHtml || '';
    setCoding(!!d.codeHtml);
    photoBlob = null; removeImage = false; showPicture(d.imageUrl);
    var only = d.audience || [];
    document.querySelector('input[name="anAud"][value="' + (only.length ? 'some' : 'all') + '"]').checked = true;
    $('anDepartments').hidden = !only.length;
    document.querySelectorAll('.an-department').forEach(function (c) { c.checked = only.indexOf(c.value) >= 0; });
    $('anStart').value = (d.startsAt || '').slice(0, 16);
    $('anEnd').value = (d.endsAt || '').slice(0, 16);
    $('anActive').checked = d.active !== false;
    $('anAgainWrap').hidden = !d.id;
    $('anAgain').checked = false;
    $('anMsg').textContent = '';
    savedRange = null;
    window.CBM.openDialog('anDialog');
  }
  function save() {
    var btn = $('anSave'), msg = $('anMsg'), title = $('anTitle').value.trim(), only = [];
    msg.textContent = '';
    if (!title) { msg.textContent = 'Please write a title.'; $('anTitle').focus(); return; }
    if (coding() && !codeText()) { msg.textContent = 'Write the code, or turn Code off.'; $('anCode').focus(); return; }
    if (!coding() && !$('anBody').textContent.trim() && !photoUrl) { msg.textContent = 'Write a message or add a picture.'; $('anBody').focus(); return; }
    if (chosen()) {
      document.querySelectorAll('.an-department:checked').forEach(function (c) { only.push(c.value); });
      if (!only.length) { msg.textContent = 'Tick at least one department, or choose Everyone.'; return; }
    }
    var fd = new FormData();
    if ($('anId').value) fd.append('id', $('anId').value);
    fd.append('title', title);
    fd.append('fromOffice', $('anFrom').value.trim());
    fd.append('body', coding() ? '' : $('anBody').innerHTML);
    fd.append('code', codeText());
    only.forEach(function (k) { fd.append('audience', k); });
    fd.append('startsAt', $('anStart').value);
    fd.append('endsAt', $('anEnd').value);
    fd.append('active', $('anActive').checked);
    fd.append('askAgain', $('anAgain').checked);
    fd.append('removeImage', removeImage);
    if (photoBlob) fd.append('photo', photoBlob, 'announcement.jpg');
    btn.disabled = true;
    post(BASE + '/save', fd).then(reload, function (e) { msg.textContent = e.message; btn.disabled = false; });
  }
  function preview() {
    show([{ title: $('anTitle').value.trim() || '(no title)', from: $('anFrom').value.trim(), bodyHtml: coding() ? '' : $('anBody').innerHTML, codeHtml: codeText(), imageUrl: photoUrl,
      posted: new Date().toLocaleDateString('en-US', { month: 'short', day: 'numeric', year: 'numeric' }) }], { preview: true });
  }

  // ---------- Who pressed Okay ----------
  function drawPeople() {
    var body = $('anPeople'), q = $('anFind').value.trim().toLowerCase();
    document.querySelectorAll('#anPeopleDialog [data-tab]').forEach(function (b) { b.classList.toggle('on', b.getAttribute('data-tab') === tab); });
    $('anAtHead').textContent = tab === 'okayed' ? 'Pressed Okay' : '';
    var list = people ? people[tab].filter(function (p) { return (p.name + ' ' + p.username + ' ' + p.department).toLowerCase().indexOf(q) >= 0; }) : [];
    body.textContent = '';
    function row(cells, span) {
      var tr = document.createElement('tr');
      cells.forEach(function (v) { var td = document.createElement('td'); td.textContent = v || ''; if (span) { td.colSpan = 3; td.className = 'text-center text-muted py-4'; } tr.appendChild(td); });
      body.appendChild(tr);
    }
    if (!list.length) row([!people ? 'Loading…' : q ? 'No match.' : tab === 'okayed' ? 'Nobody yet.' : 'Everyone has pressed Okay.'], true);
    list.forEach(function (p) { row([p.name + ' (' + p.username + ')', p.department, p.at]); });
  }
  function openPeople(id) {
    respId = id; people = null; tab = 'okayed';
    $('anFind').value = ''; $('anPeopleTitle').textContent = 'Who pressed Okay'; $('anOkN').textContent = $('anWaitN').textContent = '0';
    $('anCsv').href = BASE + '/' + id + '/responses.csv';
    drawPeople();
    window.CBM.openDialog('anPeopleDialog');
    get(BASE + '/' + id + '/responses').then(function (d) {
      if (respId !== id) return;
      people = d;
      $('anPeopleTitle').textContent = d.title;
      $('anOkN').textContent = d.okayed.length; $('anWaitN').textContent = d.waiting.length;
      drawPeople();
    }, function (e) { $('anPeopleDialog').close(); fail(e); });
  }

  // ---------- Page set-up, also after the sidebar swapped the page ----------
  function init() {
    var d = $('anDialog');
    if (!d || d.dataset.ready) return;
    d.dataset.ready = '1';
    var tools = $('anTools'), area = $('anBody');
    tools.addEventListener('mousedown', function (e) { if (e.target.closest('button')) e.preventDefault(); });  // keep the selected words
    tools.querySelectorAll('[data-cmd]').forEach(function (b) { b.addEventListener('click', function () { exec(b.getAttribute('data-cmd')); }); });
    tools.querySelector('[data-block]').addEventListener('change', function (e) { exec('formatBlock', '<' + e.target.value + '>'); e.target.value = 'p'; });
    tools.querySelector('[data-size]').addEventListener('change', function (e) { if (e.target.value) exec('fontSize', e.target.value); e.target.value = ''; });
    tools.querySelector('[data-link]').addEventListener('click', function () {
      saveRange();
      var url = window.prompt('Link address (https://…)', 'https://');
      if (!url || url === 'https://') return;
      exec('createLink', /^(https?:|mailto:)/i.test(url) ? url : 'https://' + url);
    });
    tools.querySelectorAll('.an-swatch-wrap').forEach(buildSwatches);
    $('anCodeBtn').addEventListener('click', function () { setCoding(!coding()); (coding() ? $('anCode') : area).focus(); });
    $('anCodeSample').addEventListener('click', function () { $('anCode').value = SAMPLE; codeNote(); $('anCode').focus(); });
    $('anCode').addEventListener('input', codeNote);
    d.addEventListener('click', function (e) { if (!e.target.closest('.an-swatch-wrap')) closeSwatches(); });
    d.addEventListener('keydown', function (e) { if (e.key === 'Escape') e.preventDefault(); });   // never lose a half-written text
    area.addEventListener('drop', function (e) { if (e.dataTransfer && e.dataTransfer.files.length) e.preventDefault(); });

    $('anPhoto').addEventListener('change', function (e) {
      var f = e.target.files && e.target.files[0];
      e.target.value = '';
      if (!f) return;
      shrink(f).then(function (b) { photoBlob = b; removeImage = false; showPicture(URL.createObjectURL(b)); $('anMsg').textContent = ''; },
        function (err) { $('anMsg').textContent = err.message; });
    });
    $('anPicRemove').addEventListener('click', function () { photoBlob = null; removeImage = true; showPicture(''); });
    document.querySelectorAll('input[name="anAud"]').forEach(function (r) { r.addEventListener('change', function () { $('anDepartments').hidden = !chosen(); }); });
    document.querySelectorAll('[data-an-new]').forEach(function (b) { b.addEventListener('click', function () { fill(); }); });
    $('anPreview').addEventListener('click', preview);
    $('anSave').addEventListener('click', save);
    $('anFind').addEventListener('input', drawPeople);
    document.querySelectorAll('#anPeopleDialog [data-tab]').forEach(function (b) { b.addEventListener('click', function () { tab = b.getAttribute('data-tab'); drawPeople(); }); });

    document.querySelectorAll('.an-row').forEach(function (row) {
      var id = row.getAttribute('data-id'), url = BASE + '/' + id;
      row.addEventListener('click', function (e) {
        var b = e.target.closest('[data-act]'), act = b && b.getAttribute('data-act');
        if (act === 'edit') get(url).then(fill, fail);
        else if (act === 'preview') get(url).then(function (a) { show([a], { preview: true }); }, fail);
        else if (act === 'people') openPeople(id);
        else if (act === 'toggle') { var fd = new FormData(); fd.append('active', b.getAttribute('data-active') !== 'true'); post(url + '/active', fd).then(reload, fail); }
        else if (act === 'delete') window.CBM.confirm({ title: 'Delete announcement', message: 'Delete this announcement and the record of who pressed Okay? This cannot be undone.', ok: 'Delete', tone: 'danger' })
          .then(function (yes) { if (yes) post(url + '/delete', new FormData()).then(reload, fail); });
      });
    });
  }
  init();
  document.addEventListener('app:navigated', init);
})();
