/*
 * Chat between staff (Messenger-style), on every page of the portal.
 *
 *  - The chat button in the top bar (and the round button at the bottom right) opens the list of people and groups.
 *  - Chats open as small windows at the bottom; minimized chats become round "chat heads".
 *  - The Messages page (/Messages) shows the same chats as a full inbox.
 *  - Pictures and files: the picture and paperclip buttons, pasting a picture, or dropping files on a chat.
 *  - One live connection (SockJS + STOMP) per tab; it survives moving between pages (only <main> is swapped).
 *
 * Server: /Messages/api/... (ChatController) and the live connection /chat-ws (ChatSocketConfig).
 *   send   /app/chat.send {to|groupId, content, clientId}, /app/chat.typing {to|groupId}
 *   listen /user/queue/{messages,sent,typing,seen,group,group-event}, /topic/presence
 */
(function () {
  'use strict';
  if (window.__cbmChat) return;
  window.__cbmChat = true;

  var root = document.getElementById('cw-root');
  if (!root) return;
  var ME = root.getAttribute('data-me') || '';
  if (!ME) return;
  var INBOX_URL = root.getAttribute('data-inbox') || '/Messages';
  var API = INBOX_URL.replace(/\/$/, '') + '/api';
  var SOCKJS_URL = root.getAttribute('data-sockjs');
  var STOMP_URL = root.getAttribute('data-stomp');
  var SOCKET_URL = root.getAttribute('data-socket') || '/chat-ws';
  var STORE_KEY = 'cbm-chat:v1:' + ME;
  var MAX_FILE = 10 * 1024 * 1024;
  var FILE_TYPES = '.pdf,.png,.jpg,.jpeg,.webp,.gif,.heic,.txt,.csv,.doc,.docx,.xls,.xlsx,.ppt,.pptx,.dwg,.dxf,.zip';

  // ------------------------------------------------------------------
  // Small helpers
  // ------------------------------------------------------------------
  function $(sel, el) { return (el || document).querySelector(sel); }
  function esc(s) {
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }
  function linkify(text) {
    return esc(text).replace(/(https?:\/\/[^\s<]+)/g, '<a href="$1" target="_blank" rel="noopener">$1</a>');
  }
  function csrf() { return window.CBM && window.CBM.csrf ? window.CBM.csrf() : null; }
  function headers(extra) {
    var h = { 'X-Requested-With': 'fetch', 'Accept': 'application/json' };
    var t = csrf(); if (t) h[t.header] = t.token;
    for (var k in extra || {}) h[k] = extra[k];
    return h;
  }
  function getJSON(url) {
    return fetch(url, { credentials: 'same-origin', headers: headers() })
      .then(function (r) { if (!r.ok) throw new Error(r.status); return r.json(); });
  }
  function postJSON(url, body) {
    return fetch(url, { method: 'POST', credentials: 'same-origin', headers: headers({ 'Content-Type': 'application/json' }), body: JSON.stringify(body || {}) })
      .then(function (r) {
        if (r.status === 204) return {};
        return r.json().catch(function () { return {}; }).then(function (d) {
          if (!r.ok) throw new Error(d.error || (r.status === 403 ? 'Your session expired. Refresh the page.' : 'Something went wrong (' + r.status + ').'));
          return d;
        });
      });
  }
  function parseAt(at) {
    if (!at) return null;
    var d = new Date(String(at).replace(' ', 'T'));
    return isNaN(d) ? null : d;
  }
  function sameDay(a, b) { return a.getFullYear() === b.getFullYear() && a.getMonth() === b.getMonth() && a.getDate() === b.getDate(); }
  function clock(d) { return d.toLocaleTimeString([], { hour: 'numeric', minute: '2-digit' }); }
  function shortWhen(d) {
    if (!d) return '';
    var now = new Date();
    if (sameDay(d, now)) return clock(d);
    if ((now - d) / 86400000 < 6) return d.toLocaleDateString([], { weekday: 'short' });
    return d.toLocaleDateString([], { month: 'short', day: 'numeric' });
  }
  function dayLabel(d) {
    var now = new Date(), y = new Date(now); y.setDate(now.getDate() - 1);
    if (sameDay(d, now)) return 'Today ' + clock(d);
    if (sameDay(d, y)) return 'Yesterday ' + clock(d);
    return d.toLocaleDateString([], { weekday: 'short', month: 'short', day: 'numeric' }) + ' ' + clock(d);
  }
  function nowIso() {
    var d = new Date(), p = function (n) { return (n < 10 ? '0' : '') + n; };
    return d.getFullYear() + '-' + p(d.getMonth() + 1) + '-' + p(d.getDate()) + 'T' + p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds());
  }
  function size(n) {
    if (n == null) return '';
    if (n < 1024) return n + ' B';
    if (n < 1024 * 1024) return Math.round(n / 1024) + ' KB';
    return (n / 1024 / 1024).toFixed(1) + ' MB';
  }
  var COLORS = ['#22385a', '#1d5fbf', '#17803d', '#a15c00', '#5b3fb0', '#0f6e7a', '#9a3412', '#3b4a5e'];
  function colorFor(name) {
    var h = 0; for (var i = 0; i < name.length; i++) h = (h * 31 + name.charCodeAt(i)) | 0;
    return COLORS[Math.abs(h) % COLORS.length];
  }
  function initials(name) {
    var parts = String(name || '?').replace(/,/g, ' ').trim().split(/\s+/).filter(Boolean);
    if (!parts.length) return '?';
    return (parts[0][0] + (parts.length > 1 ? parts[parts.length - 1][0] : '')).toUpperCase();
  }
  function avatar(c, px) {
    var style = 'width:' + px + 'px;height:' + px + 'px;';
    if (c && c.isGroup) return '<span class="cw-av cw-gav" style="' + style + 'font-size:' + Math.round(px * 0.42) + 'px"><i class="bi bi-people-fill"></i></span>';
    if (c && c.photo) return '<span class="cw-av" style="' + style + '"><img src="' + esc(c.photo) + '" alt="" loading="lazy"></span>';
    var name = (c && c.name) || '?';
    return '<span class="cw-av" style="' + style + 'background:' + colorFor(name) + ';font-size:' + Math.round(px * 0.36) + 'px">' + esc(initials(name)) + '</span>';
  }
  function badgeText(n) { return n > 99 ? '99+' : String(n); }
  function firstName(name) {
    var n = String(name || '').trim();
    var comma = n.indexOf(',');
    if (comma > 0 && n.slice(comma + 1).trim()) return n.slice(comma + 1).trim().split(/\s+/)[0];
    return n.split(/\s+/)[0];
  }
  function fileIcon(name) {
    var ext = String(name || '').split('.').pop().toLowerCase();
    if (ext === 'pdf') return 'bi-file-earmark-pdf';
    if (ext === 'doc' || ext === 'docx') return 'bi-file-earmark-word';
    if (ext === 'xls' || ext === 'xlsx' || ext === 'csv') return 'bi-file-earmark-excel';
    if (ext === 'ppt' || ext === 'pptx') return 'bi-file-earmark-ppt';
    if (ext === 'zip') return 'bi-file-earmark-zip';
    if (ext === 'dwg' || ext === 'dxf') return 'bi-rulers';
    return 'bi-file-earmark-text';
  }
  function previewOf(m) {
    var t = String(m.content || '').replace(/\s+/g, ' ').trim();
    if (m.file) t = (m.file.image ? '📷 Photo' : '📎 ' + m.file.name) + (t ? ' · ' + t : '');
    return t;
  }

  // ------------------------------------------------------------------
  // Emoji picker
  // ------------------------------------------------------------------
  var EMOJI = [
    ['😀', '😀 😃 😄 😁 😆 😅 🤣 😂 🙂 😉 😊 😇 🥰 😍 🤩 😘 😋 😛 😜 🤪 🤗 🤭 🤫 🤔 🤐 🤨 😐 😑 😶 😏 😒 🙄 😬 😌 😔 😪 😴 😷 🤒 🤕 🥵 🥶 😵 🤯 🥳 😎 🤓 🧐 😕 😟 🙁 😮 😯 😲 😳 🥺 😦 😧 😨 😰 😥 😢 😭 😱 😖 😣 😞 😓 😩 😫 🥱 😤 😡 😠 🤬'],
    ['👍', '👍 👎 👌 🤌 ✌️ 🤞 🤟 🤘 🤙 👈 👉 👆 👇 ☝️ ✋ 🤚 🖐️ 👋 👏 🙌 👐 🤲 🙏 🤝 💪 ✍️ 👀 🧠 🫶 🙋 🙆 🙅 🤷 🤦 💁 🙇 👷 👷‍♀️ 🧑‍🔧 🧑‍💼 🧑‍🏭'],
    ['❤️', '❤️ 🧡 💛 💚 💙 💜 🤎 🖤 🤍 💔 💕 💯 💢 💥 💫 💦 🔥 ✨ ⭐ 🌟 ⚡ ☀️ 🌈 ☁️ 🌧️ ⛈️ 🌊 🌸 🌻 🍀 🌱 🌴'],
    ['🏗️', '🏗️ 🧱 🪵 🔩 🔧 🔨 🪛 ⚙️ 🛠️ ⛏️ 🪚 📐 📏 🦺 ⛑️ 🚧 🚚 🚛 🏠 🏢 🏭 ☀️ 🔌 💡 🔋 📦 🧾 💵 💰 📈 📉 📊 📅 ⏰ ✅ ☑️ ❌ ❗ ❓ ⚠️ 🚫 📌 📎 📝 📞 📱 💻 📷'],
    ['🍔', '🍎 🍌 🍉 🍇 🍓 🥭 🍍 🥥 🍞 🍳 🍗 🍖 🍔 🍟 🍕 🍝 🍜 🍲 🍛 🍚 🍙 🍰 🧁 🍫 🍩 🍪 ☕ 🍵 🥤 🧃 🍺']
  ];
  var RECENT_EMOJI_KEY = 'cbm-chat:emoji';
  function recentEmoji() { try { return JSON.parse(localStorage.getItem(RECENT_EMOJI_KEY) || '[]'); } catch (e) { return []; } }
  function rememberEmoji(e) {
    try {
      var r = recentEmoji().filter(function (x) { return x !== e; });
      r.unshift(e);
      localStorage.setItem(RECENT_EMOJI_KEY, JSON.stringify(r.slice(0, 24)));
    } catch (err) { /* private mode */ }
  }
  var emojiPop = null, emojiTarget = null, emojiAnchor = null;
  function closeEmoji() { if (emojiPop) emojiPop.remove(); emojiPop = null; emojiTarget = null; emojiAnchor = null; }
  function insertAtCaret(ta, text) {
    var s = ta.selectionStart == null ? ta.value.length : ta.selectionStart;
    var e = ta.selectionEnd == null ? ta.value.length : ta.selectionEnd;
    ta.value = ta.value.slice(0, s) + text + ta.value.slice(e);
    ta.focus();
    try { ta.setSelectionRange(s + text.length, s + text.length); } catch (err) { /* ignore */ }
    ta.dispatchEvent(new Event('input', { bubbles: true }));
  }
  function openEmoji(anchor, ta) {
    if (emojiPop && emojiAnchor === anchor) { closeEmoji(); return; }
    closeEmoji();
    emojiTarget = ta; emojiAnchor = anchor;
    var tabs = EMOJI.slice();
    var recent = recentEmoji();
    if (recent.length) tabs.unshift(['🕘', recent.join(' ')]);
    var pop = document.createElement('div');
    pop.className = 'cw-emoji-pop';
    pop.setAttribute('role', 'dialog');
    pop.setAttribute('aria-label', 'Emoji');
    pop.innerHTML = '<div class="cw-emoji-tabs">' + tabs.map(function (t, i) {
      return '<button type="button" data-tab="' + i + '"' + (i === 0 ? ' class="on"' : '') + '>' + t[0] + '</button>';
    }).join('') + '</div><div class="cw-emoji-grid"></div>';
    var grid = pop.querySelector('.cw-emoji-grid');
    function show(i) {
      grid.innerHTML = tabs[i][1].split(' ').filter(Boolean).map(function (e) {
        return '<button type="button" data-e="' + e + '" aria-label="' + e + '">' + e + '</button>';
      }).join('');
      Array.prototype.forEach.call(pop.querySelectorAll('.cw-emoji-tabs button'), function (b) {
        b.classList.toggle('on', b.getAttribute('data-tab') === String(i));
      });
    }
    show(0);
    pop.addEventListener('mousedown', function (e) { e.preventDefault(); });
    pop.addEventListener('click', function (e) {
      var tab = e.target.closest('[data-tab]');
      if (tab) { show(+tab.getAttribute('data-tab')); return; }
      var b = e.target.closest('[data-e]');
      if (b && emojiTarget) { var em = b.getAttribute('data-e'); rememberEmoji(em); insertAtCaret(emojiTarget, em); }
    });
    document.body.appendChild(pop);
    var r = anchor.getBoundingClientRect();
    var w = pop.offsetWidth, h = pop.offsetHeight;
    var left = Math.min(window.innerWidth - w - 8, Math.max(8, r.left));
    var top = r.top - h - 6;
    if (top < 8) top = Math.min(window.innerHeight - h - 8, r.bottom + 6);
    pop.style.left = left + 'px';
    pop.style.top = top + 'px';
    emojiPop = pop;
  }
  document.addEventListener('mousedown', function (e) {
    if (emojiPop && !emojiPop.contains(e.target) && !(emojiAnchor && emojiAnchor.contains(e.target))) closeEmoji();
  });
  window.addEventListener('resize', closeEmoji);
  function onlyEmoji(text) {
    var t = String(text || '').trim();
    if (!t || t.length > 24) return false;
    try {
      if (!/^(?:\p{Extended_Pictographic}|\p{Emoji_Modifier}|\uFE0F|\u200D|\s)+$/u.test(t)) return false;
      return (t.match(/\p{Extended_Pictographic}/gu) || []).length <= 3;
    } catch (e) { return false; }
  }

  // ------------------------------------------------------------------
  // Badges (top bar button, sidebar, round button, tab title)
  // ------------------------------------------------------------------
  var baseTitle = document.title;
  function setChatTotal(n) {
    ['chatBadge', 'chatNavCount'].forEach(function (id) {
      var b = document.getElementById(id);
      if (!b) return;
      b.textContent = badgeText(n);
      b.hidden = !(n > 0);
    });
    if (ui) { ui.launcherBadge.textContent = badgeText(n); ui.launcherBadge.hidden = !(n > 0); }
    if (!/^\(\d+\+?\) /.test(document.title)) baseTitle = document.title;
    document.title = (n > 0 && document.hidden) ? '(' + badgeText(n) + ') ' + baseTitle : baseTitle;
  }

  // The top bar uses backdrop-filter, which would trap position:fixed children: move the chat to <body>.
  document.body.appendChild(root);

  // ------------------------------------------------------------------
  // State
  // ------------------------------------------------------------------
  var contacts = {};   // "12" -> {key,name,photo,online,unread,last,lastMine,lastAt}
  var groups = {};     // "g:5" -> {key,id,name,isGroup,memberCount,unread,last,lastAt,lastFromName,lastSystem}
  var loaded = false;
  var wins = {};       // key -> chat window
  var heads = [];      // keys shown as chat heads
  var panelOpen = false;
  var stomp = null, connected = false, retry = 0;
  var offlineTimers = {};
  var inbox = null;    // the Messages page, when it is showing: {el, list, search, pane, key}

  function save() {
    try {
      var open = Object.keys(wins).filter(function (k) { return !wins[k].inInbox; }).map(function (k) { return { u: k, min: false }; });
      heads.forEach(function (k) { if (!wins[k]) open.push({ u: k, min: true }); });
      sessionStorage.setItem(STORE_KEY, JSON.stringify({ open: open, panel: panelOpen }));
    } catch (e) { /* private mode */ }
  }
  function restore() { try { return JSON.parse(sessionStorage.getItem(STORE_KEY) || 'null'); } catch (e) { return null; } }
  function isGroupKey(k) { return String(k).indexOf('g:') === 0; }
  function groupId(k) { return String(k).slice(2); }
  function contact(k) {
    k = String(k);
    if (isGroupKey(k)) {
      if (!groups[k]) groups[k] = { key: k, id: groupId(k), name: 'Group', isGroup: true, memberCount: 0, online: false, unread: 0, placeholder: true };
      return groups[k];
    }
    if (!contacts[k]) contacts[k] = { key: k, name: 'Someone', photo: null, online: false, unread: 0, unknown: true };
    return contacts[k];
  }
  function totalUnread() {
    var n = 0;
    Object.keys(contacts).forEach(function (k) { n += contacts[k].unread || 0; });
    Object.keys(groups).forEach(function (k) { n += groups[k].unread || 0; });
    return n;
  }
  function isMobile() { return window.innerWidth <= 576; }
  function maxWindows() { return isMobile() ? 1 : Math.max(1, Math.min(3, Math.floor((window.innerWidth - 120) / 350))); }

  // ------------------------------------------------------------------
  // Skeleton
  // ------------------------------------------------------------------
  root.innerHTML =
    '<div class="cw-windows" aria-live="polite"></div>' +
    '<div class="cw-panel" role="dialog" aria-label="Chats" hidden>' +
    '  <div class="cw-panel-head"><h3>Chats</h3>' +
    '    <button type="button" class="cw-icon-btn cw-new-btn" title="New group chat"><i class="bi bi-people"></i>New group</button>' +
    '    <a class="cw-icon-btn" href="' + esc(INBOX_URL) + '" title="Open Messages" aria-label="Open Messages"><i class="bi bi-arrows-angle-expand"></i></a>' +
    '    <button type="button" class="cw-icon-btn cw-panel-close" title="Close" aria-label="Close chats"><i class="bi bi-x-lg"></i></button></div>' +
    '  <label class="cw-search"><i class="bi bi-search"></i><input type="search" placeholder="Search people and groups" aria-label="Search people and groups"></label>' +
    '  <div class="cw-conn" hidden>Reconnecting… messages still send.</div>' +
    '  <div class="cw-list"><div class="cw-empty">Loading…</div></div>' +
    '</div>' +
    '<div class="cw-side"><button type="button" class="cw-launcher" aria-label="Open chats" title="Chats">' +
    '  <i class="bi bi-chat-dots-fill"></i><span class="cw-badge" hidden>0</span></button>' +
    '  <div class="cw-heads"></div></div>' +
    '<div class="cw-modal" hidden><div class="cw-dialog" role="dialog" aria-modal="true"></div></div>' +
    '<input type="file" class="cw-pick-pic" accept="image/*" multiple hidden>' +
    '<input type="file" class="cw-pick-file" accept="' + FILE_TYPES + '" multiple hidden>';

  var ui = {
    windows: $('.cw-windows', root),
    panel: $('.cw-panel', root),
    list: $('.cw-list', root),
    search: $('.cw-search input', root),
    conn: $('.cw-conn', root),
    launcher: $('.cw-launcher', root),
    launcherBadge: $('.cw-launcher .cw-badge', root),
    heads: $('.cw-heads', root),
    modal: $('.cw-modal', root),
    dialog: $('.cw-dialog', root),
    pickPic: $('.cw-pick-pic', root),
    pickFile: $('.cw-pick-file', root)
  };
  var hdrBtn = document.getElementById('chatButton');

  // ------------------------------------------------------------------
  // People and groups
  // ------------------------------------------------------------------
  var loading = null;
  function loadContacts() {
    if (loading) return loading;
    loading = Promise.all([
      getJSON(API + '/contacts'),
      getJSON(API + '/groups').catch(function () { return null; })
    ]).then(function (res) {
      res[0].forEach(function (c) { contacts[c.key] = Object.assign(contacts[c.key] || {}, c, { unknown: false }); });
      if (res[1]) applyGroups(res[1]);
      loaded = true;
      setChatTotal(totalUnread());
      renderList(); refreshHeads();
      Object.keys(wins).forEach(renderWinHead);
    }).catch(function () {
      [ui.list, inbox && inbox.list].forEach(function (l) {
        if (l) l.innerHTML = '<div class="cw-empty"><i class="bi bi-wifi-off"></i>Couldn’t load your chats.</div>';
      });
    }).then(function () { loading = null; });
    return loading;
  }
  function applyGroups(list) {
    var seen = {};
    list.forEach(function (g) {
      var k = 'g:' + g.id;
      seen[k] = true;
      groups[k] = Object.assign(groups[k] || {}, g, { key: k, isGroup: true, online: false, placeholder: false });
      if (!g.last) delete groups[k].last;
    });
    Object.keys(groups).forEach(function (k) {
      if (!seen[k] && !groups[k].placeholder) { delete groups[k]; if (wins[k]) closeChat(k); removeHead(k); }
    });
  }
  function loadGroups() {
    return getJSON(API + '/groups').then(function (list) {
      applyGroups(list);
      setChatTotal(totalUnread());
      renderList(); refreshHeads();
      Object.keys(wins).forEach(renderWinHead);
    }).catch(function () { /* keep what we have */ });
  }

  function listHtml(q, active) {
    q = (q || '').trim().toLowerCase();
    var all = Object.keys(contacts).map(function (k) { return contacts[k]; }).filter(function (c) { return !c.unknown; })
      .concat(Object.keys(groups).map(function (k) { return groups[k]; }).filter(function (g) { return !g.placeholder; }));
    if (q) all = all.filter(function (c) { return String(c.name).toLowerCase().indexOf(q) >= 0; });
    var recent = all.filter(function (c) { return c.last != null; }).sort(function (a, b) { return a.lastAt < b.lastAt ? 1 : -1; });
    var others = all.filter(function (c) { return c.last == null; }).sort(function (a, b) {
      if (a.online !== b.online) return a.online ? -1 : 1;
      return String(a.name).localeCompare(String(b.name));
    });
    if (!recent.length && !others.length) {
      return '<div class="cw-empty"><i class="bi bi-people"></i>' + (q ? 'No one matches “' + esc(q) + '”.' : 'No one else has an account yet.') + '</div>';
    }
    var row = function (c) {
      var who = c.lastSystem ? '' : c.lastMine ? 'You: ' : (c.isGroup && c.lastFromName ? c.lastFromName + ': ' : '');
      var prev = c.last != null
        ? '<span class="cw-prev"><span class="cw-prev-text">' + esc(who) + esc(c.last) + '</span><span class="t">· ' + esc(shortWhen(parseAt(c.lastAt))) + '</span></span>'
        : '<span class="cw-prev">' + (c.isGroup ? esc(c.memberCount + ' people') : c.online ? 'Active now' : 'Say hello 👋') + '</span>';
      return '<button type="button" class="cw-contact' + (c.unread ? ' unread' : '') + (active === c.key ? ' active' : '') + '" data-u="' + esc(c.key) + '">' +
        '<span class="cw-av-wrap">' + avatar(c, 44) + (c.online ? '<span class="cw-dot"></span>' : '') + '</span>' +
        '<span class="cw-meta"><span class="cw-name">' + esc(c.name) + '</span>' + prev + '</span>' +
        (c.unread ? '<span class="cw-pill">' + badgeText(c.unread) + '</span>' : '') + '</button>';
    };
    var html = '';
    if (recent.length) html += '<div class="cw-section">Recent</div>' + recent.map(row).join('');
    if (others.length) html += '<div class="cw-section">' + (recent.length ? 'Everyone else' : 'People') + '</div>' + others.map(row).join('');
    return html;
  }
  function renderList() {
    if (!loaded) return;
    if (panelOpen) ui.list.innerHTML = listHtml(ui.search.value);
    if (inbox) inbox.list.innerHTML = listHtml(inbox.search.value, inbox.key);
  }

  function openPanel() {
    if (inbox) { if (isMobile()) showInboxList(); else inbox.search.focus(); return; }
    panelOpen = true;
    ui.panel.hidden = false;
    if (hdrBtn) hdrBtn.setAttribute('aria-expanded', 'true');
    ui.launcher.setAttribute('aria-expanded', 'true');
    if (!loaded) ui.list.innerHTML = '<div class="cw-empty">Loading…</div>';
    renderList();
    loadContacts();
    syncFullscreen();
    if (!isMobile()) setTimeout(function () { ui.search.focus(); }, 30);
    save();
  }
  function closePanel() {
    panelOpen = false;
    ui.panel.hidden = true;
    if (hdrBtn) hdrBtn.setAttribute('aria-expanded', 'false');
    ui.launcher.setAttribute('aria-expanded', 'false');
    syncFullscreen();
    save();
  }
  function togglePanel() { if (panelOpen) closePanel(); else openPanel(); }
  function syncFullscreen() {
    root.classList.toggle('cw-fullscreen', !inbox && isMobile() && (panelOpen || Object.keys(wins).length > 0));
  }

  ui.launcher.addEventListener('click', togglePanel);
  if (hdrBtn) hdrBtn.addEventListener('click', togglePanel);
  $('.cw-new-btn', root).addEventListener('click', function () { openGroupDialog(null); });
  $('.cw-panel-close', root).addEventListener('click', closePanel);
  ui.search.addEventListener('input', renderList);
  ui.list.addEventListener('click', function (e) {
    var b = e.target.closest('.cw-contact');
    if (!b) return;
    openChat(b.getAttribute('data-u'), true);
    if (isMobile()) closePanel();
  });
  document.addEventListener('keydown', function (e) {
    if (e.key !== 'Escape') return;
    if (emojiPop) { closeEmoji(); return; }
    if (!ui.modal.hidden) { closeModal(); return; }
    if (panelOpen) closePanel();
  });
  document.addEventListener('mousedown', function (e) {
    if (!ui.modal.hidden || (emojiPop && emojiPop.contains(e.target))) return;
    if (panelOpen && !ui.panel.contains(e.target) && !ui.launcher.contains(e.target) && !(hdrBtn && hdrBtn.contains(e.target))) closePanel();
  });

  // ------------------------------------------------------------------
  // Chat heads (minimized chats and new messages)
  // ------------------------------------------------------------------
  function addHead(k, pop) {
    if (wins[k] || inbox) return;
    var i = heads.indexOf(k);
    if (i >= 0) heads.splice(i, 1);
    heads.unshift(k);
    if (heads.length > 5) heads.length = 5;
    refreshHeads(pop ? k : null);
    save();
  }
  function removeHead(k) {
    var i = heads.indexOf(k);
    if (i >= 0) { heads.splice(i, 1); refreshHeads(); save(); }
  }
  function refreshHeads(popped) {
    ui.heads.innerHTML = heads.slice().reverse().map(function (k) {
      var c = contact(k);
      return '<div class="cw-head" role="button" tabindex="0" data-u="' + esc(k) + '"' + (k === popped ? '' : ' style="animation:none"') + ' aria-label="Chat with ' + esc(c.name) + '">' +
        avatar(c, 48) + (c.online ? '<span class="cw-dot"></span>' : '') +
        (c.unread ? '<span class="cw-badge">' + badgeText(c.unread) + '</span>' : '') +
        '<button type="button" class="cw-head-x" aria-label="Close chat head"><i class="bi bi-x"></i></button>' +
        '<span class="cw-head-tip">' + esc(c.name) + (c.unread && c.last ? ': ' + esc(String(c.last).slice(0, 40)) : '') + '</span></div>';
    }).join('');
  }
  ui.heads.addEventListener('click', function (e) {
    var h = e.target.closest('.cw-head');
    if (!h) return;
    var k = h.getAttribute('data-u');
    if (e.target.closest('.cw-head-x')) { removeHead(k); return; }
    openChat(k, true);
  });
  ui.heads.addEventListener('keydown', function (e) {
    var h = e.target.closest('.cw-head');
    if (h && (e.key === 'Enter' || e.key === ' ')) { e.preventDefault(); openChat(h.getAttribute('data-u'), true); }
  });

  // ------------------------------------------------------------------
  // Chat windows
  // ------------------------------------------------------------------
  function openChat(k, focus) {
    k = String(k);
    if (!k || k === ME) return;
    removeHead(k);
    var w = wins[k];
    if (inbox) {
      if (inbox.key && inbox.key !== k && wins[inbox.key] && wins[inbox.key].inInbox) closeChat(inbox.key);
      if (!w) w = createWindow(k);
      w.inInbox = true;
      inbox.pane.innerHTML = '';
      inbox.pane.appendChild(w.el);
      inbox.key = k;
      inbox.el.classList.add('cw-ibx-open');
      renderList();
      try { history.replaceState(history.state, '', INBOX_URL + '?chat=' + encodeURIComponent(k)); } catch (e) { /* ignore */ }
    } else {
      if (!w) {
        var keys = Array.prototype.map.call(ui.windows.children, function (el) { return el.getAttribute('data-u'); });
        while (keys.length >= maxWindows()) minimize(keys.pop());
        w = createWindow(k);
      }
      ui.windows.insertBefore(w.el, ui.windows.firstChild);
    }
    syncFullscreen();
    if (!w.loaded) loadHistory(k);
    if (focus && !isMobile()) setTimeout(function () { w.input.focus(); }, 30);
    markRead(k);
    save();
  }

  function createWindow(k) {
    var el = document.createElement('section');
    el.className = 'cw-win';
    el.setAttribute('data-u', k);
    el.setAttribute('aria-label', 'Chat');
    el.innerHTML =
      '<header class="cw-win-head">' +
      '  <button type="button" class="cw-hbtn cw-back" title="Back to chats" aria-label="Back to chats"><i class="bi bi-arrow-left"></i></button>' +
      '  <span class="cw-av-wrap cw-win-av"></span>' +
      '  <span class="cw-win-title"><strong></strong><span class="cw-sub"></span></span>' +
      (isGroupKey(k) ? '  <button type="button" class="cw-hbtn cw-info" title="Group info" aria-label="Group info"><i class="bi bi-info-circle"></i></button>' : '') +
      '  <button type="button" class="cw-hbtn cw-min" title="Minimize" aria-label="Minimize chat"><i class="bi bi-dash-lg"></i></button>' +
      '  <button type="button" class="cw-hbtn cw-close" title="Close" aria-label="Close chat"><i class="bi bi-x-lg"></i></button>' +
      '</header>' +
      '<div class="cw-msgs" role="log" aria-live="polite"><div class="cw-empty">Loading…</div></div>' +
      '<div class="cw-typing" hidden><span><i></i><i></i><i></i></span><em></em> is typing</div>' +
      '<div class="cw-drop" hidden><i class="bi bi-cloud-arrow-up"></i>Drop to send</div>' +
      '<form class="cw-compose">' +
      '<button type="button" class="cw-tool cw-pic-btn" title="Send a picture" aria-label="Send a picture"><i class="bi bi-image"></i></button>' +
      '<button type="button" class="cw-tool cw-file-btn" title="Attach a file" aria-label="Attach a file"><i class="bi bi-paperclip"></i></button>' +
      '<textarea rows="1" placeholder="Aa" aria-label="Message"></textarea>' +
      '<button type="button" class="cw-tool cw-emoji-btn" title="Emoji" aria-label="Insert emoji"><i class="bi bi-emoji-smile"></i></button>' +
      '<button type="submit" class="cw-send" aria-label="Send" disabled><i class="bi bi-send-fill"></i></button></form>';
    var w = {
      k: k, el: el, loaded: false, msgs: [], oldestId: null, hasMore: false, inInbox: false,
      body: $('.cw-msgs', el), input: $('textarea', el), sendBtn: $('.cw-send', el),
      typingEl: $('.cw-typing', el), typingTimer: null, lastTypingSent: 0
    };
    wins[k] = w;
    renderWinHead(k);

    $('.cw-win-head', el).addEventListener('click', function (e) {
      if (e.target.closest('.cw-close')) { closeChat(k); return; }
      if (e.target.closest('.cw-info')) { openGroupInfo(k); return; }
      if (e.target.closest('.cw-back')) { if (w.inInbox) showInboxList(); else minimize(k); return; }
      if (w.inInbox) return;
      minimize(k);
    });
    $('.cw-emoji-btn', el).addEventListener('click', function (e) { e.preventDefault(); openEmoji(e.currentTarget, w.input); });
    $('.cw-pic-btn', el).addEventListener('click', function () { pickFor(k, ui.pickPic); });
    $('.cw-file-btn', el).addEventListener('click', function () { pickFor(k, ui.pickFile); });
    el.addEventListener('mousedown', function () { el.classList.remove('alert'); markRead(k); });
    w.input.addEventListener('focus', function () { el.classList.remove('alert'); markRead(k); });
    w.input.addEventListener('input', function () {
      w.input.style.height = 'auto';
      w.input.style.height = Math.min(110, w.input.scrollHeight) + 'px';
      w.sendBtn.disabled = !w.input.value.trim();
      var now = Date.now();
      if (connected && w.input.value && now - w.lastTypingSent > 2500) {
        w.lastTypingSent = now;
        try { stomp.send('/app/chat.typing', {}, JSON.stringify(target(k))); } catch (e) { /* ignore */ }
      }
    });
    w.input.addEventListener('keydown', function (e) {
      if (e.key === 'Enter' && !e.shiftKey && !e.isComposing) { e.preventDefault(); send(k); }
      if (e.key === 'Escape' && !w.inInbox && !emojiPop) minimize(k);
    });
    w.input.addEventListener('paste', function (e) {
      var items = e.clipboardData && e.clipboardData.files;
      if (items && items.length) { e.preventDefault(); sendFiles(k, items); }
    });
    $('form', el).addEventListener('submit', function (e) { e.preventDefault(); send(k); });
    w.body.addEventListener('click', function (e) {
      if (e.target.closest('.cw-older')) { loadHistory(k, true); return; }
      var pic = e.target.closest('[data-pic]');
      if (pic && !e.ctrlKey && !e.metaKey) { e.preventDefault(); showPicture(pic.getAttribute('data-pic'), pic.getAttribute('data-name')); return; }
      var failed = e.target.closest('.cw-row.failed');
      if (failed) retrySend(k, failed.getAttribute('data-cid'));
    });
    // Drop files on the chat to send them.
    var depth = 0, drop = $('.cw-drop', el);
    var hasFiles = function (e) { return e.dataTransfer && Array.prototype.indexOf.call(e.dataTransfer.types || [], 'Files') >= 0; };
    el.addEventListener('dragenter', function (e) { if (!hasFiles(e)) return; e.preventDefault(); depth++; drop.hidden = false; });
    el.addEventListener('dragover', function (e) { if (hasFiles(e)) e.preventDefault(); });
    el.addEventListener('dragleave', function () { if (--depth <= 0) { depth = 0; drop.hidden = true; } });
    el.addEventListener('drop', function (e) {
      if (!hasFiles(e)) return;
      e.preventDefault(); depth = 0; drop.hidden = true;
      sendFiles(k, e.dataTransfer.files);
    });
    return w;
  }

  function renderWinHead(k) {
    var w = wins[k]; if (!w) return;
    var c = contact(k);
    $('.cw-win-av', w.el).innerHTML = avatar(c, 34) + (c.online ? '<span class="cw-dot"></span>' : '');
    $('.cw-win-title strong', w.el).textContent = c.name;
    $('.cw-sub', w.el).textContent = c.isGroup ? (c.memberCount || 0) + ' people' : c.online ? 'Active now' : 'Offline';
  }

  function minimize(k) {
    var w = wins[k]; if (!w) return;
    w.el.remove();
    delete wins[k];
    addHead(k, false);
    syncFullscreen();
  }
  function closeChat(k) {
    var w = wins[k]; if (!w) return;
    w.el.remove();
    delete wins[k];
    if (inbox && inbox.key === k) inbox.key = null;
    syncFullscreen();
    save();
  }

  function historyUrl(k, before) {
    return (isGroupKey(k) ? API + '/groups/' + encodeURIComponent(groupId(k)) + '/history' : API + '/history/' + encodeURIComponent(k)) +
      (before ? '?before=' + before : '');
  }
  function fromServer(r) {
    return { id: r.id, from: String(r.from), content: r.content || '', at: parseAt(r.at), seen: !!r.seen, state: 'sent', file: r.file || null, note: !!r.note, fromName: r.fromName };
  }
  function loadHistory(k, older) {
    var w = wins[k]; if (!w) return;
    var keepFromBottom = older ? w.body.scrollHeight - w.body.scrollTop : 0;
    return getJSON(historyUrl(k, older ? w.oldestId : null)).then(function (rows) {
      if (wins[k] !== w) return;
      var mapped = rows.map(fromServer);
      mapped.forEach(function (m) {   // names of people in a group
        if (m.fromName && m.from !== ME) { var c = contact(m.from); if (c.unknown) { c.name = m.fromName; } }
      });
      if (older) w.msgs = mapped.concat(w.msgs);
      else {
        var ids = {}; mapped.forEach(function (m) { ids[m.id] = true; });
        w.msgs = mapped.concat(w.msgs.filter(function (m) { return !m.id || !ids[m.id]; }));
      }
      w.hasMore = rows.length >= 40;
      var firstWithId = w.msgs.filter(function (m) { return m.id; })[0];
      if (firstWithId) w.oldestId = firstWithId.id;
      w.loaded = true;
      renderMsgs(k);
      if (older) w.body.scrollTop = w.body.scrollHeight - keepFromBottom;
      else scrollDown(w);
    }).catch(function () {
      if (wins[k] === w && !w.loaded) w.body.innerHTML = '<div class="cw-empty">Couldn’t load messages.</div>';
    });
  }

  function fileHtml(m, mine) {
    var f = m.file;
    if (f.image) {
      var src = f.local || f.thumb || f.url;
      var bar = m.state === 'pending' ? '<span class="cw-progress"><i style="width:' + Math.round((m.progress || 0) * 100) + '%"></i></span>' : '';
      return '<a class="cw-pic" href="' + esc(f.url || '#') + '" target="_blank" rel="noopener" data-pic="' + esc(f.local || f.url) + '" data-name="' + esc(f.name) + '">' +
        '<img src="' + esc(src) + '" alt="' + esc(f.name) + '" loading="lazy">' + bar + '</a>';
    }
    var href = f.url ? f.url + (f.url.indexOf('?') < 0 && f.url.charAt(0) === '/' ? '?download=1' : '') : '#';
    var bar2 = m.state === 'pending' ? '<span class="cw-progress"><i style="width:' + Math.round((m.progress || 0) * 100) + '%"></i></span>' : '';
    return '<a class="cw-file' + (mine ? ' mine' : '') + '" href="' + esc(href) + '"' + (m.state === 'sent' ? ' download="' + esc(f.name) + '"' : '') + '>' +
      '<i class="bi ' + fileIcon(f.name) + '"></i><span class="cw-file-meta"><span class="cw-file-name">' + esc(f.name) + '</span>' +
      '<span class="cw-file-size">' + esc(size(f.size)) + '</span></span>' + (m.state === 'sent' ? '<i class="bi bi-download cw-file-dl"></i>' : '') + bar2 + '</a>';
  }

  function renderMsgs(k) {
    var w = wins[k]; if (!w) return;
    var c = contact(k);
    if (!w.msgs.length) {
      w.body.innerHTML = '<div class="cw-empty cw-hello">' + avatar(c, 64) +
        '<strong>' + esc(c.name) + '</strong>Say hello to start the conversation.<br><small>You can also send pictures and files.</small></div>';
      return;
    }
    var group = isGroupKey(k);
    var html = w.hasMore ? '<button type="button" class="cw-older">Load earlier messages</button>' : '';
    var prev = null, prevAt = null, lastMineIdx = -1;
    w.msgs.forEach(function (m, i) { if (m.from === ME && !m.note) lastMineIdx = i; });
    w.msgs.forEach(function (m, i) {
      var next = w.msgs[i + 1];
      var newDay = !prevAt || !m.at || (m.at - prevAt) > 3600000 || !sameDay(m.at, prevAt);
      var newBlock = newDay || !prev;
      if (newDay && m.at) html += '<div class="cw-day">' + esc(dayLabel(m.at)) + '</div>';
      if (m.at) prevAt = m.at;
      if (m.note) { html += '<div class="cw-note">' + esc(m.content) + '</div>'; prev = null; return; }
      var first = newBlock || !prev || prev.from !== m.from;
      var nextBreak = !next || next.note || next.from !== m.from || (next.at && m.at && ((next.at - m.at) > 3600000 || !sameDay(next.at, m.at)));
      var mine = m.from === ME;
      var sender = mine ? null : group ? contact(m.from) : c;
      var cls = 'cw-row' + (mine ? ' mine' : '') + (first ? ' first' : '') + (nextBreak ? ' last' : '') +
        (first && prev && !newBlock ? ' gap' : '') + (m.state === 'pending' ? ' pending' : '') + (m.state === 'failed' ? ' failed' : '') + (m.file ? ' has-file' : '');
      var title = m.at ? ' title="' + esc(dayLabel(m.at)) + '"' : '';
      if (group && !mine && first) html += '<div class="cw-who">' + esc(sender.name) + '</div>';
      var inner = '';
      if (m.file) inner += fileHtml(m, mine);
      if (m.content) inner += '<div class="cw-bubble' + (onlyEmoji(m.content) ? ' cw-big' : '') + '"' + title + '>' + linkify(m.content) + '</div>';
      html += '<div class="' + cls + '"' + (m.cid ? ' data-cid="' + esc(m.cid) + '"' : '') + '>' +
        (mine ? '' : avatar(sender, 26)) + '<div class="cw-stack"' + (m.content ? '' : title) + '>' + inner + '</div></div>';
      if (m.state === 'failed' && m.error) html += '<div class="cw-status cw-status-err">' + esc(m.error) + '</div>';
      else if (i === lastMineIdx) {
        var status = m.state === 'pending' ? (m.file ? 'Uploading…' : 'Sending…') : m.state === 'failed' ? 'Not sent · tap to try again' : (m.seen && !group ? 'Seen' : 'Sent');
        html += '<div class="cw-status">' + status + '</div>';
      }
      prev = m;
    });
    w.body.innerHTML = html;
    // Pictures change the height once they load: stay at the bottom.
    if (nearBottom(w, 400)) {
      Array.prototype.forEach.call(w.body.querySelectorAll('.cw-pic img'), function (img) {
        if (!img.complete) img.addEventListener('load', function () { if (nearBottom(w, 400)) scrollDown(w); }, { once: true });
      });
    }
  }
  function scrollDown(w) { w.body.scrollTop = w.body.scrollHeight; }
  function nearBottom(w, px) { return w.body.scrollHeight - w.body.scrollTop - w.body.clientHeight < (px || 80); }

  // ------------------------------------------------------------------
  // Sending text
  // ------------------------------------------------------------------
  function target(k) { return isGroupKey(k) ? { groupId: +groupId(k) } : { to: +k }; }
  function newCid() { return 'c' + Date.now().toString(36) + Math.random().toString(36).slice(2, 7); }
  function touchList(k, m) {
    var c = contact(k);
    c.last = previewOf(m); c.lastMine = true; c.lastSystem = false; c.lastAt = nowIso();
    renderList();
  }
  function send(k) {
    var w = wins[k]; if (!w) return;
    var text = w.input.value.trim();
    if (!text) return;
    var m = { cid: newCid(), from: ME, content: text.slice(0, 4000), at: new Date(), seen: false, state: 'pending' };
    w.msgs.push(m);
    w.input.value = '';
    w.input.style.height = 'auto';
    w.sendBtn.disabled = true;
    renderMsgs(k); scrollDown(w);
    transmit(k, m);
    touchList(k, m);
  }
  function transmit(k, m) {
    var body = Object.assign(target(k), { content: m.content, clientId: m.cid });
    if (connected) {
      try {
        stomp.send('/app/chat.send', {}, JSON.stringify(body));
        setTimeout(function () { if (m.state === 'pending') { m.state = 'failed'; renderMsgs(k); } }, 10000);
        return;
      } catch (e) { /* fall back to HTTP */ }
    }
    postJSON(API + '/send', body).then(function (r) { applySent(k, m, r); })
      .catch(function (e) { m.state = 'failed'; m.error = e.message; renderMsgs(k); });
  }
  function retrySend(k, cid) {
    var w = wins[k]; if (!w) return;
    var m = w.msgs.filter(function (x) { return x.cid === cid; })[0];
    if (!m) return;
    m.state = 'pending'; m.error = null; m.progress = 0;
    renderMsgs(k);
    if (m.blob) upload(k, m); else transmit(k, m);
  }
  /** The server saved one of my messages: give it its id and time. */
  function applySent(k, m, r) {
    if (!r || !r.id) return;
    m.id = r.id; m.state = 'sent'; m.at = parseAt(r.at) || m.at; m.error = null;
    if (r.file) {
      var local = m.file && m.file.local;
      m.file = r.file;
      if (local) m.file.local = local;   // keep showing the picture already on screen
    }
    var w = wins[k];
    if (w) { var stick = nearBottom(w); renderMsgs(k); if (stick) scrollDown(w); }
  }

  // ------------------------------------------------------------------
  // Sending pictures and files
  // ------------------------------------------------------------------
  var pickingFor = null;
  function pickFor(k, input) { pickingFor = k; input.value = ''; input.click(); }
  [ui.pickPic, ui.pickFile].forEach(function (input) {
    input.addEventListener('change', function () {
      if (pickingFor && input.files && input.files.length) sendFiles(pickingFor, input.files);
      input.value = '';
    });
  });
  function sendFiles(k, list) {
    var w = wins[k]; if (!w) return;
    Array.prototype.slice.call(list, 0, 10).forEach(function (f) {
      var image = /^image\//.test(f.type || '');
      var m = { cid: newCid(), from: ME, content: '', at: new Date(), seen: false, state: 'pending', progress: 0, blob: f,
        file: { name: f.name || 'picture.png', type: f.type, size: f.size, image: image, url: null } };
      if (image && window.URL && URL.createObjectURL) m.file.local = URL.createObjectURL(f);
      w.msgs.push(m);
      if (f.size > MAX_FILE) { m.state = 'failed'; m.error = '“' + m.file.name + '” is larger than 10 MB.'; m.blob = null; }
      else upload(k, m);
      touchList(k, m);
    });
    renderMsgs(k); scrollDown(w);
  }
  function upload(k, m) {
    var fd = new FormData();
    var t = target(k);
    fd.append('file', m.blob, m.file.name);
    if (t.groupId) fd.append('groupId', t.groupId); else fd.append('to', t.to);
    fd.append('clientId', m.cid);
    var xhr = new XMLHttpRequest();
    xhr.open('POST', API + '/file');
    xhr.setRequestHeader('X-Requested-With', 'fetch');
    xhr.setRequestHeader('Accept', 'application/json');
    var c = csrf(); if (c) xhr.setRequestHeader(c.header, c.token);
    xhr.upload.onprogress = function (e) {
      if (!e.lengthComputable) return;
      m.progress = e.loaded / e.total;
      var w = wins[k]; if (!w) return;
      var bar = w.body.querySelector('[data-cid="' + m.cid + '"] .cw-progress i');
      if (bar) bar.style.width = Math.round(m.progress * 100) + '%';
    };
    xhr.onload = function () {
      var r = null; try { r = JSON.parse(xhr.responseText); } catch (e) { /* not JSON */ }
      if (xhr.status >= 200 && xhr.status < 300 && r && r.id) { m.blob = null; applySent(k, m, r); return; }
      m.state = 'failed';
      m.error = (r && r.error) || (xhr.status === 403 ? 'Your session expired. Refresh the page.' : xhr.status === 413 ? 'The file is too large.' : 'Not sent. Tap to try again.');
      if (r && r.error) m.blob = null;   // the server refused it: trying again will not help
      renderMsgs(k);
    };
    xhr.onerror = function () { m.state = 'failed'; m.error = 'Not sent (no connection). Tap to try again.'; renderMsgs(k); };
    xhr.send(fd);
  }

  // ------------------------------------------------------------------
  // Picture viewer
  // ------------------------------------------------------------------
  function showPicture(src, name) {
    ui.dialog.className = 'cw-dialog cw-dialog-pic';
    ui.dialog.innerHTML = '<div class="cw-dialog-head"><h4>' + esc(name || 'Picture') + '</h4>' +
      '<a class="cw-icon-btn" href="' + esc(src) + '" target="_blank" rel="noopener" title="Open full size" aria-label="Open full size"><i class="bi bi-box-arrow-up-right"></i></a>' +
      '<button type="button" class="cw-icon-btn" data-x aria-label="Close"><i class="bi bi-x-lg"></i></button></div>' +
      '<div class="cw-pic-view"><img src="' + esc(src) + '" alt="' + esc(name || '') + '"></div>';
    ui.modal.hidden = false;
    $('[data-x]', ui.dialog).addEventListener('click', closeModal);
  }

  // ------------------------------------------------------------------
  // Read receipts
  // ------------------------------------------------------------------
  var readTimers = {};
  function markRead(k) {
    var c = contact(k);
    if (!c.unread) return;
    c.unread = 0;
    setChatTotal(totalUnread());
    renderList(); refreshHeads();
    clearTimeout(readTimers[k]);
    readTimers[k] = setTimeout(function () { postJSON(readUrl(k)).catch(function () {}); }, 150);
  }
  function readUrl(k) {
    return isGroupKey(k) ? API + '/groups/' + encodeURIComponent(groupId(k)) + '/read' : API + '/read/' + encodeURIComponent(k);
  }

  // ------------------------------------------------------------------
  // Group chats: new group, add people, info, rename, leave
  // ------------------------------------------------------------------
  function closeModal() {
    ui.modal.hidden = true;
    ui.dialog.className = 'cw-dialog';
    ui.dialog.innerHTML = '';
  }
  ui.modal.addEventListener('mousedown', function (e) { if (e.target === ui.modal) closeModal(); });

  function openGroupDialog(addTo, existing) {
    var already = {};
    (existing || []).forEach(function (k) { already[k] = true; });
    var picked = {};
    var g = addTo ? contact(addTo) : null;
    ui.dialog.className = 'cw-dialog';
    ui.dialog.innerHTML =
      '<div class="cw-dialog-head"><h4>' + (g ? 'Add people to ' + esc(g.name) : 'New group chat') + '</h4>' +
      '<button type="button" class="cw-icon-btn" data-x aria-label="Close"><i class="bi bi-x-lg"></i></button></div>' +
      '<div class="cw-dialog-body">' +
      (g ? '' : '<label class="cw-label" for="cwGroupName">Group name</label><input id="cwGroupName" class="cw-field" maxlength="80" placeholder="e.g. Site team – Mandaue solar">') +
      '<span class="cw-label">People</span>' +
      '<input type="search" class="cw-field" data-q placeholder="Search people" aria-label="Search people">' +
      '<div class="cw-chips"></div><div class="cw-picklist"></div><div class="cw-err"></div></div>' +
      '<div class="cw-dialog-foot"><button type="button" class="cw-btn" data-x>Cancel</button>' +
      '<button type="button" class="cw-btn primary" data-ok disabled>' + (g ? 'Add' : 'Create group') + '</button></div>';
    ui.modal.hidden = false;
    var list = $('.cw-picklist', ui.dialog), chips = $('.cw-chips', ui.dialog), q = $('[data-q]', ui.dialog);
    var ok = $('[data-ok]', ui.dialog), err = $('.cw-err', ui.dialog), nameEl = $('#cwGroupName', ui.dialog);
    function people() {
      return Object.keys(contacts).map(function (k) { return contacts[k]; })
        .filter(function (c) { return !c.unknown && !already[c.key]; })
        .sort(function (a, b) { return String(a.name).localeCompare(String(b.name)); });
    }
    function refresh() {
      var term = (q.value || '').trim().toLowerCase();
      var rows = people().filter(function (c) { return !term || String(c.name).toLowerCase().indexOf(term) >= 0; });
      list.innerHTML = rows.length ? rows.slice(0, 300).map(function (c) {
        return '<label class="cw-pick"><input type="checkbox" value="' + esc(c.key) + '"' + (picked[c.key] ? ' checked' : '') + '>' +
          avatar(c, 30) + '<span>' + esc(c.name) + '</span></label>';
      }).join('') : '<div class="cw-empty" style="padding:20px">No one found.</div>';
      chips.innerHTML = Object.keys(picked).map(function (k) { return '<span class="cw-chip">' + esc(contact(k).name) + '</span>'; }).join('');
      ok.disabled = !Object.keys(picked).length || (nameEl && !nameEl.value.trim());
    }
    list.addEventListener('change', function (e) {
      var cb = e.target; if (!cb.value) return;
      if (cb.checked) picked[cb.value] = true; else delete picked[cb.value];
      refresh();
    });
    q.addEventListener('input', refresh);
    if (nameEl) nameEl.addEventListener('input', refresh);
    ui.dialog.querySelectorAll('[data-x]').forEach(function (b) { b.addEventListener('click', closeModal); });
    ok.addEventListener('click', function () {
      ok.disabled = true; err.textContent = '';
      var members = Object.keys(picked).map(Number);
      var req = g ? postJSON(API + '/groups/' + encodeURIComponent(g.id) + '/members', { members: members })
        : postJSON(API + '/groups', { name: nameEl.value.trim(), members: members });
      req.then(function (res) {
        closeModal();
        var key = g ? addTo : 'g:' + res.id;
        return loadGroups().then(function () {
          if (wins[key]) { wins[key].loaded = false; loadHistory(key); }
          openChat(key, true);
          if (isMobile()) closePanel();
        });
      }).catch(function (e) { err.textContent = e.message; ok.disabled = false; });
    });
    if (!loaded) loadContacts().then(refresh); else refresh();
    setTimeout(function () { (nameEl || q).focus(); }, 30);
  }

  function openGroupInfo(key) {
    var g = contact(key);
    ui.dialog.className = 'cw-dialog';
    ui.dialog.innerHTML = '<div class="cw-dialog-head"><h4>' + esc(g.name) + '</h4>' +
      '<button type="button" class="cw-icon-btn" data-x aria-label="Close"><i class="bi bi-x-lg"></i></button></div>' +
      '<div class="cw-dialog-body"><div class="cw-empty" style="padding:20px">Loading…</div></div>';
    ui.modal.hidden = false;
    $('[data-x]', ui.dialog).addEventListener('click', closeModal);
    getJSON(API + '/groups/' + encodeURIComponent(g.id)).then(function (d) {
      if (ui.modal.hidden) return;
      var body = $('.cw-dialog-body', ui.dialog);
      body.innerHTML =
        '<label class="cw-label" for="cwRename">Group name</label>' +
        '<div class="cw-rename"><input id="cwRename" class="cw-field" maxlength="80" value="' + esc(d.name) + '">' +
        '<button type="button" class="cw-btn" data-rename>Save</button></div>' +
        '<span class="cw-label">' + d.members.length + ' people</span>' +
        '<div>' + d.members.map(function (p) {
          return '<div class="cw-member">' + avatar({ name: p.name, photo: p.photo }, 32) +
            '<span>' + esc(p.name) + (p.key === ME ? ' <small>(you)</small>' : '') + (p.admin ? ' <small>· created the group</small>' : '') + '</span></div>';
        }).join('') + '</div><div class="cw-err"></div>';
      var foot = document.createElement('div');
      foot.className = 'cw-dialog-foot';
      foot.innerHTML = '<button type="button" class="cw-btn danger" data-leave><i class="bi bi-box-arrow-left"></i> Leave group</button>' +
        '<button type="button" class="cw-btn primary" data-add><i class="bi bi-person-plus"></i> Add people</button>';
      ui.dialog.appendChild(foot);
      var err = $('.cw-err', body);
      $('[data-rename]', body).addEventListener('click', function () {
        var name = $('#cwRename', body).value.trim();
        if (!name || name === d.name) return;
        postJSON(API + '/groups/' + encodeURIComponent(g.id) + '/rename', { name: name })
          .then(function () { closeModal(); loadGroups(); })
          .catch(function (e) { err.textContent = e.message; });
      });
      $('[data-add]', foot).addEventListener('click', function () {
        openGroupDialog(key, d.members.map(function (p) { return p.key; }));
      });
      $('[data-leave]', foot).addEventListener('click', function () {
        if (!window.confirm('Leave "' + d.name + '"? You will stop getting its messages.')) return;
        postJSON(API + '/groups/' + encodeURIComponent(g.id) + '/leave', {})
          .then(function () {
            closeModal(); closeChat(key); removeHead(key); delete groups[key];
            if (inbox) showInboxEmpty();
            renderList(); setChatTotal(totalUnread());
          })
          .catch(function (e) { err.textContent = e.message; });
      });
    }).catch(function () {
      var body = $('.cw-dialog-body', ui.dialog);
      if (body) body.innerHTML = '<div class="cw-empty" style="padding:20px">Couldn’t load this group.</div>';
    });
  }

  // ------------------------------------------------------------------
  // The Messages page (full inbox)
  // ------------------------------------------------------------------
  function mountInbox() {
    var el = document.getElementById('cw-inbox');
    if (inbox && inbox.el === el) return;
    if (inbox) unmountInbox();
    if (!el) return;
    if (panelOpen) closePanel();
    el.innerHTML =
      '<aside class="cw-ibx-side">' +
      '  <div class="cw-panel-head"><h3>Chats</h3><button type="button" class="cw-icon-btn cw-new-btn" title="New group chat"><i class="bi bi-people"></i>New group</button></div>' +
      '  <label class="cw-search"><i class="bi bi-search"></i><input type="search" placeholder="Search people and groups" aria-label="Search people and groups"></label>' +
      '  <div class="cw-list"><div class="cw-empty">Loading…</div></div>' +
      '</aside>' +
      '<div class="cw-ibx-main"></div>';
    inbox = { el: el, list: $('.cw-list', el), search: $('.cw-search input', el), pane: $('.cw-ibx-main', el), key: null };
    root.classList.add('cw-inbox-on');
    $('.cw-new-btn', el).addEventListener('click', function () { openGroupDialog(null); });
    inbox.search.addEventListener('input', renderList);
    inbox.list.addEventListener('click', function (e) {
      var b = e.target.closest('.cw-contact');
      if (b) openChat(b.getAttribute('data-u'), true);
    });
    showInboxEmpty();
    renderList();
    var want = null;
    try { want = new URLSearchParams(location.search).get('chat'); } catch (e) { /* old browser */ }
    var start = function () {
      if (want && want !== ME && (contacts[want] && !contacts[want].unknown || groups[want] && !groups[want].placeholder)) openChat(want, true);
    };
    if (loaded) { start(); loadContacts(); } else loadContacts().then(start);
    syncFullscreen();
  }
  function unmountInbox() {
    if (!inbox) return;
    if (inbox.key && wins[inbox.key] && wins[inbox.key].inInbox) closeChat(inbox.key);
    inbox = null;
    root.classList.remove('cw-inbox-on');
    syncFullscreen();
  }
  function showInboxEmpty() {
    if (!inbox) return;
    inbox.key = null;
    inbox.el.classList.remove('cw-ibx-open');
    inbox.pane.innerHTML = '<div class="cw-empty cw-ibx-empty"><i class="bi bi-chat-square-text"></i><strong>Your messages</strong>' +
      'Pick someone on the left to chat, or start a group chat.<br><small>Send pictures and files with the picture and paperclip buttons, or drop them on the chat.</small></div>';
    renderList();
  }
  function showInboxList() {
    if (!inbox) return;
    if (inbox.key && wins[inbox.key]) closeChat(inbox.key);
    showInboxEmpty();
    try { history.replaceState(history.state, '', INBOX_URL); } catch (e) { /* ignore */ }
  }
  document.addEventListener('app:navigated', mountInbox);

  // ------------------------------------------------------------------
  // Live events
  // ------------------------------------------------------------------
  var audio = null;
  function playSound() {
    try {
      var C = window.AudioContext || window.webkitAudioContext;
      if (!C) return;
      audio = audio || new C();
      var t = audio.currentTime, o = audio.createOscillator(), g = audio.createGain();
      o.type = 'sine';
      o.frequency.setValueAtTime(880, t);
      o.frequency.setValueAtTime(660, t + 0.12);
      g.gain.setValueAtTime(0.0001, t);
      g.gain.exponentialRampToValueAtTime(0.12, t + 0.02);
      g.gain.exponentialRampToValueAtTime(0.0001, t + 0.38);
      o.connect(g); g.connect(audio.destination);
      o.start(t); o.stop(t + 0.4);
    } catch (e) { /* ignore */ }
  }

  function onIncoming(msg, key) {
    var k = key || String(msg.from);
    var c = contact(k);
    if (key) {
      var sender = contact(msg.from);
      if (msg.fromName && sender.unknown) sender.name = msg.fromName;
      c.lastFromName = firstName(msg.fromName || sender.name);
      c.lastSystem = false;
    } else if (msg.fromName && c.unknown) { c.name = msg.fromName; c.unknown = false; }
    var m = fromServer(msg);
    c.last = previewOf(m); c.lastMine = false; c.lastAt = msg.at || nowIso();
    var w = wins[k];
    if (w) {
      var stick = nearBottom(w);
      w.msgs.push(m);
      if (w.loaded) renderMsgs(k);
      if (stick) scrollDown(w);
      w.typingEl.hidden = true;
      var active = !document.hidden && (document.activeElement === w.input || w.inInbox);
      if (active) { c.unread = 0; postJSON(readUrl(k)).catch(function () {}); }
      else { c.unread = (c.unread || 0) + 1; w.el.classList.add('alert'); playSound(); }
    } else {
      c.unread = (c.unread || 0) + 1;
      addHead(k, true);
      playSound();
    }
    setChatTotal(totalUnread());
    renderList(); refreshHeads();
  }

  function onSentEcho(msg, key) {
    var k = key || (msg.to != null ? String(msg.to) : null); if (!k) return;
    var w = wins[k];
    var c = contact(k);
    var m0 = fromServer(msg);
    c.last = previewOf(m0); c.lastMine = true; c.lastSystem = false; c.lastAt = msg.at || c.lastAt;
    if (w) {
      var mine = w.msgs.filter(function (x) { return msg.clientId && x.cid === msg.clientId; })[0];
      if (mine) applySent(k, mine, msg);
      else if (!w.msgs.some(function (x) { return x.id && x.id === msg.id; })) {   // sent from another tab
        var stick = nearBottom(w);
        w.msgs.push(m0);
        renderMsgs(k);
        if (stick) scrollDown(w);
      }
    }
    renderList();
  }

  function onGroupMessage(msg) {
    if (!msg || !msg.groupId) return;
    var key = 'g:' + msg.groupId;
    var handle = function () { if (String(msg.from) === ME) onSentEcho(msg, key); else onIncoming(msg, key); };
    if (groups[key] && !groups[key].placeholder) handle();
    else loadGroups().then(handle);   // a group I was just added to
  }

  function onGroupEvent(ev) {
    if (!ev || !ev.groupId) return;
    var key = 'g:' + ev.groupId;
    loadGroups().then(function () {
      var w = wins[key];
      if (w && groups[key]) { w.loaded = false; loadHistory(key); }
      if (ev.type === 'added' && groups[key] && !wins[key] && heads.indexOf(key) < 0 && groups[key].unread) addHead(key, true);
    });
  }

  function onTyping(ev) {
    var w = wins[ev.groupId ? 'g:' + ev.groupId : String(ev.from)]; if (!w) return;
    $('em', w.typingEl).textContent = firstName(contact(ev.from).name);
    var stick = nearBottom(w);
    w.typingEl.hidden = false;
    if (stick) scrollDown(w);
    clearTimeout(w.typingTimer);
    w.typingTimer = setTimeout(function () { w.typingEl.hidden = true; }, 3500);
  }

  function onSeen(ev) {
    var k = String(ev.from);
    var w = wins[k]; if (!w) return;
    var stick = nearBottom(w);
    w.msgs.forEach(function (m) { if (m.from === ME) m.seen = true; });
    renderMsgs(k);
    if (stick) scrollDown(w);
  }

  function onPresence(p) {
    if (!p || !p.key || String(p.key) === ME) return;
    var k = String(p.key);
    var c = contacts[k]; if (!c) return;
    clearTimeout(offlineTimers[k]);
    var apply = function (on) { c.online = on; renderList(); refreshHeads(); renderWinHead(k); };
    if (p.online) apply(true);
    else offlineTimers[k] = setTimeout(function () { apply(false); }, 6000);   // ignore page reloads
  }

  // ------------------------------------------------------------------
  // Live connection (SockJS + STOMP)
  // ------------------------------------------------------------------
  function loadScript(src) {
    return new Promise(function (resolve, reject) {
      var s = document.createElement('script'); s.src = src; s.onload = resolve; s.onerror = reject;
      document.head.appendChild(s);
    });
  }
  function ensureLibs() {
    var p = Promise.resolve();
    if (typeof window.SockJS === 'undefined') p = p.then(function () { return loadScript(SOCKJS_URL); });
    if (typeof window.Stomp === 'undefined') p = p.then(function () { return loadScript(STOMP_URL); });
    return p;
  }
  function setConnected(on) {
    connected = on;
    ui.conn.hidden = on;
  }
  function connect() {
    ensureLibs().then(function () {
      var client = window.Stomp.over(new window.SockJS(SOCKET_URL));
      client.debug = null;
      stomp = client;
      client.connect({}, function () {
        var reconnect = retry > 0;
        setConnected(true);
        retry = 0;
        var json = function (fn) { return function (frame) { try { fn(JSON.parse(frame.body)); } catch (e) { /* bad frame */ } }; };
        client.subscribe('/user/queue/messages', json(function (m) { onIncoming(m, null); }));
        client.subscribe('/user/queue/sent', json(function (m) { onSentEcho(m, null); }));
        client.subscribe('/user/queue/typing', json(onTyping));
        client.subscribe('/user/queue/seen', json(onSeen));
        client.subscribe('/user/queue/group', json(onGroupMessage));
        client.subscribe('/user/queue/group-event', json(onGroupEvent));
        client.subscribe('/topic/presence', json(onPresence));
        if (reconnect) {   // catch up on anything missed while offline
          loadContacts();
          Object.keys(wins).forEach(function (k) { loadHistory(k); });
        }
      }, function () {
        setConnected(false);
        retry = Math.min(retry + 1, 6);
        setTimeout(connect, 1000 * Math.pow(2, retry));   // 2 s, 4 s … 64 s
      });
    }).catch(function () {
      setConnected(false);
      retry = Math.min(retry + 1, 6);
      setTimeout(connect, 1000 * Math.pow(2, retry));
    });
  }

  document.addEventListener('visibilitychange', function () {
    if (document.hidden) return;
    setChatTotal(totalUnread());
    Object.keys(wins).forEach(function (k) {
      if (document.activeElement === wins[k].input || wins[k].inInbox) markRead(k);
    });
  });
  window.addEventListener('resize', function () {
    var keys = Array.prototype.map.call(ui.windows.children, function (el) { return el.getAttribute('data-u'); });
    while (keys.length > maxWindows()) minimize(keys.pop());
    syncFullscreen();
  });

  // ------------------------------------------------------------------
  // Start
  // ------------------------------------------------------------------
  var state = restore();
  var startInbox = !!document.getElementById('cw-inbox');
  loadContacts().then(function () {
    if (state && state.open) {
      state.open.slice().reverse().forEach(function (o) {
        if (!o || !o.u) return;
        if (isGroupKey(o.u) ? !groups[o.u] || groups[o.u].placeholder : !contacts[o.u] || contacts[o.u].unknown) return;
        if (o.min || startInbox) addHead(o.u, false); else openChat(o.u, false);
      });
    }
    if (state && state.panel && !isMobile() && !startInbox) openPanel();
  });
  if (startInbox) mountInbox();
  connect();
  // Safety net for the badge when the live connection is down for long.
  setInterval(function () {
    if (connected || document.hidden) return;
    getJSON(API + '/unread').then(function (d) { if (!loaded) setChatTotal(d.chats || 0); else loadContacts(); }).catch(function () {});
  }, 120000);
})();
