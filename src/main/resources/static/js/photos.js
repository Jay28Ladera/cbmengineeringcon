/*
 * Photos: shrink pictures before upload, preview chosen photos, and view photos full size.
 * Loaded once; all handlers are delegated from `document` so they work after in-app navigation.
 *
 *   <form data-compress="1600" enctype="multipart/form-data">  pictures in this form's file inputs are
 *       resized to at most 1600 px on the long side (JPEG) before the form is sent. Other files pass as they are.
 *   <input type="file" data-photo-preview="previewsId" data-max="15">  shows thumbnails of the chosen photos.
 *   <a data-lightbox="groupName" href="/Files/open/1">  opens the photo in a viewer with previous / next.
 */
(function () {
  'use strict';

  var MAX_REQUEST = 24 * 1024 * 1024;   // the server takes 25 MB per upload
  var SKIP_BELOW = 450 * 1024;          // small pictures are sent as they are

  var TIME_LIMIT = 20000;               // a photo that takes longer than this to shrink is sent as it is

  // Browsers draw an <img> upright (they read the phone's rotation tag), so the result is not sideways.
  function loadImage(file) {
    return new Promise(function (resolve, reject) {
      var url = URL.createObjectURL(file), img = new Image();
      img.onload = function () { resolve(img); setTimeout(function () { URL.revokeObjectURL(url); }, 1000); };
      img.onerror = function () { URL.revokeObjectURL(url); reject(new Error('unreadable')); };
      img.src = url;
    });
  }

  function shrink(file, maxSide) {
    if (!file.type || file.type.indexOf('image/') !== 0 || file.type === 'image/gif') return Promise.resolve(file);
    var limit = new Promise(function (resolve) { setTimeout(function () { resolve(file); }, TIME_LIMIT); });
    return Promise.race([work(file, maxSide), limit]);
  }

  function work(file, maxSide) {
    return loadImage(file).then(function (img) {
      var w = img.naturalWidth || img.width, h = img.naturalHeight || img.height;
      if (file.size < SKIP_BELOW && Math.max(w, h) <= maxSide) return file;
      var k = Math.min(1, maxSide / Math.max(w, h));
      var canvas = document.createElement('canvas');
      canvas.width = Math.max(1, Math.round(w * k)); canvas.height = Math.max(1, Math.round(h * k));
      var ctx = canvas.getContext('2d');
      ctx.fillStyle = '#fff'; ctx.fillRect(0, 0, canvas.width, canvas.height);
      ctx.drawImage(img, 0, 0, canvas.width, canvas.height);
      return new Promise(function (resolve) {
        canvas.toBlob(function (blob) {
          if (!blob || blob.size >= file.size) { resolve(file); return; }
          var name = (file.name || 'photo').replace(/\.[^.]+$/, '') + '.jpg';
          try { resolve(new File([blob], name, { type: 'image/jpeg', lastModified: file.lastModified })); }
          catch (e) { resolve(file); }
        }, 'image/jpeg', 0.82);
      });
    }).catch(function () { return file; });   // e.g. HEIC on a browser that can't read it: send the original
  }

  var MAX_FILE = 10 * 1024 * 1024;      // and 10 MB per file

  function setStatus(form, text, bad) {
    var el = form.querySelector('[data-compress-status]');
    if (!el) {
      var input = form.querySelector('input[type=file]');
      if (!input) return;
      el = document.createElement('div'); el.className = 'form-hint'; el.setAttribute('data-compress-status', '');
      input.insertAdjacentElement('afterend', el);
    }
    el.setAttribute('role', 'status');
    el.textContent = text || ''; el.hidden = !text;
    el.classList.toggle('text-danger', !!bad); el.classList.toggle('fw-semibold', !!text);
  }
  function free(button) { if (button) { button.disabled = false; button.classList.remove('is-busy'); } }

  // ---------- attaching files without leaving the page (the Files panel: <form data-upload>) ----------
  // What is typed in other forms of the page stays, and a save clicked meanwhile waits for the upload.
  var uploading = null, waiting = null;

  function stopWaiting() { if (waiting) { free(waiting.button); waiting = null; } }
  function failed(form, button, text) { uploading = null; free(button); stopWaiting(); setStatus(form, text, true); }
  function hasTyped() {
    return !!document.querySelector('main.content-area form[data-typed]:not([data-upload])');
  }

  function send(form, button) {
    var x = new XMLHttpRequest(), data = new FormData(form);
    uploading = form;
    x.open('POST', form.action); x.timeout = 300000;
    x.upload.onprogress = function (e) {
      if (e.lengthComputable) setStatus(form, e.loaded < e.total ? 'Uploading… ' + Math.floor(100 * e.loaded / e.total) + '%. Keep this page open.' : 'Uploaded. Saving…');
    };
    x.onload = function () {
      if (x.status >= 400) { failed(form, button, x.status === 413 ? 'The file is too large. The limit is 10 MB per file.' : 'The file was not attached (error ' + x.status + '). Try again.'); return; }
      var doc = new DOMParser().parseFromString(x.responseText, 'text/html');
      var box = form.closest('#files'), fresh = doc.getElementById('files'), error = doc.querySelector('main .alert-danger'), ok = doc.querySelector('main .alert-success');
      if (!box || !fresh) { window.location.assign(x.responseURL || window.location.href); return; }
      if (error && !ok) { failed(form, button, error.textContent.trim()); return; }
      uploading = null;
      var main = document.querySelector('main.content-area'), next = doc.querySelector('main.content-area');
      if (!waiting && !hasTyped() && main && next) {
        main.replaceWith(next);
        if (x.responseURL && x.responseURL.split('#')[0] !== window.location.href.split('#')[0]) window.history.replaceState({ app: true }, '', x.responseURL);
        document.dispatchEvent(new CustomEvent('app:navigated', { detail: { url: window.location.href } }));
        var at = document.getElementById('files'); if (at) at.scrollIntoView({ block: 'center' });
        return;
      }
      box.replaceWith(fresh);
      var again = fresh.querySelector('form[data-upload]');
      if (again) setStatus(again, 'File attached.');
      document.dispatchEvent(new CustomEvent('app:data-changed'));
      if (waiting) { var w = waiting; stopWaiting(); w.form.requestSubmit(w.button && w.button.form === w.form ? w.button : undefined); }
    };
    x.onerror = function () { failed(form, button, 'The upload did not finish. Check the internet and try again. What you typed is still here.'); };
    x.ontimeout = x.onerror;
    x.send(data);
  }

  ['input', 'change'].forEach(function (ev) {
    document.addEventListener(ev, function (e) { if (e.target.form && e.target.type !== 'file') e.target.form.setAttribute('data-typed', ''); });
  });

  document.addEventListener('click', function (e) { // lines added or removed count as typed
    var b = e.target.closest && e.target.closest('form[data-with-files] button[type=button]');
    if (b) b.form.setAttribute('data-typed', '');
  }, true);

  // Saving while a file is uploading, or with a chosen file that is not attached yet: the file first, then the save.
  document.addEventListener('submit', function (event) {
    var form = event.target;
    if (!form || form.tagName !== 'FORM' || form.hasAttribute('data-upload') || event.defaultPrevented || !form.closest('main.content-area')) return;
    var panel = document.querySelector('#files form[data-upload]'), input = panel && panel.querySelector('input[type=file]');
    var chosen = form.hasAttribute('data-with-files') && input && input.files && input.files.length;
    if (!uploading && !chosen) return;
    event.preventDefault(); event.stopImmediatePropagation();
    if (waiting) return;
    var button = event.submitter || form.querySelector('button[type=submit]');
    waiting = { form: form, button: button };
    if (button) button.classList.add('is-busy');
    if (!uploading) panel.requestSubmit();
  }, true);

  window.addEventListener('beforeunload', function (e) { if (uploading) { e.preventDefault(); e.returnValue = ''; } });

  document.addEventListener('submit', function (event) {
    var form = event.target;
    if (!form || form.tagName !== 'FORM' || !form.hasAttribute('data-compress') || event.defaultPrevented) return;
    var quiet = form.hasAttribute('data-upload');
    if (quiet && uploading) { event.preventDefault(); return; }
    if (form.dataset.compressed === '1') { delete form.dataset.compressed; return; }
    var inputs = Array.prototype.filter.call(form.querySelectorAll('input[type=file]'), function (i) { return i.files && i.files.length; });
    if (!inputs.length || !window.DataTransfer) return;
    event.preventDefault();
    if (quiet) uploading = form;

    var maxSide = parseInt(form.getAttribute('data-compress'), 10) || 1600;
    var button = event.submitter || form.querySelector('button[type=submit]');
    if (button) { button.disabled = true; button.classList.add('is-busy'); }
    var total = 0, done = 0, large = [];
    inputs.forEach(function (i) { total += i.files.length; });
    setStatus(form, 'Preparing… 0 of ' + total);

    Promise.all(inputs.map(function (input) {
      var list = Array.prototype.slice.call(input.files);
      return Promise.all(list.map(function (f) {
        return shrink(f, maxSide).then(function (out) { done++; setStatus(form, 'Preparing… ' + done + ' of ' + total); return out; });
      })).then(function (files) {
        var dt = new DataTransfer();
        files.forEach(function (f) { dt.items.add(f); if (f.size > MAX_FILE) large.push(f); });
        input.files = dt.files;
        return files.reduce(function (s, f) { return s + f.size; }, 0);
      });
    })).then(function (sizes) {
      var bytes = sizes.reduce(function (a, b) { return a + b; }, 0);
      var problem = large.length ? '"' + large[0].name + '" is ' + (large[0].size / 1048576).toFixed(1) + ' MB. The limit is 10 MB per file: make it smaller or split it.'
        : bytes > MAX_REQUEST ? 'These files are ' + (bytes / 1048576).toFixed(1) + ' MB together. The limit is 24 MB per upload: send fewer at a time.' : '';
      if (problem) { if (quiet) failed(form, button, problem); else { free(button); setStatus(form, problem, true); } return; }
      setStatus(form, 'Uploading…');
      if (quiet) { send(form, button); return; }
      form.dataset.compressed = '1';
      if (button) button.disabled = false;   // a disabled submitter would drop its name/value
      if (form.requestSubmit) form.requestSubmit(button && button.form === form ? button : undefined);
      else HTMLFormElement.prototype.submit.call(form);
    });
  });

  // ---------- previews of chosen photos ----------
  document.addEventListener('change', function (event) {
    var input = event.target;
    if (!input || input.type !== 'file' || !input.hasAttribute('data-photo-preview')) return;
    var box = document.getElementById(input.getAttribute('data-photo-preview'));
    if (!box) return;
    box.querySelectorAll('img').forEach(function (img) { URL.revokeObjectURL(img.src); });
    box.innerHTML = '';
    var max = parseInt(input.getAttribute('data-max'), 10) || 0;
    var files = Array.prototype.slice.call(input.files || []);
    files.forEach(function (f) {
      var tile = document.createElement('div');
      tile.className = 'sr-preview';
      if (f.type && f.type.indexOf('image/') === 0 && f.type !== 'image/heic') {
        var img = document.createElement('img');
        img.alt = ''; img.src = URL.createObjectURL(f);
        tile.appendChild(img);
      } else {
        tile.innerHTML = '<i class="bi bi-image"></i>';
        tile.title = f.name;
      }
      box.appendChild(tile);
    });
    var note = document.createElement('div');
    note.className = 'sr-preview-note';
    note.textContent = files.length ? files.length + (files.length === 1 ? ' photo chosen' : ' photos chosen') : '';
    if (max && files.length > max) { note.textContent += ' · up to ' + max + ' per report'; note.classList.add('text-danger'); }
    box.appendChild(note);
  });

  // ---------- full-size viewer ----------
  var viewer, viewImg, viewCap, group = [], at = 0;
  function ensureViewer() {
    if (viewer && document.body.contains(viewer)) return;
    viewer = document.createElement('dialog');
    viewer.className = 'lightbox';
    viewer.innerHTML = '<button type="button" class="lb-close" aria-label="Close"><i class="bi bi-x-lg"></i></button>'
      + '<button type="button" class="lb-prev" aria-label="Previous photo"><i class="bi bi-chevron-left"></i></button>'
      + '<figure><img alt="" /><figcaption></figcaption></figure>'
      + '<button type="button" class="lb-next" aria-label="Next photo"><i class="bi bi-chevron-right"></i></button>';
    document.body.appendChild(viewer);
    viewImg = viewer.querySelector('img'); viewCap = viewer.querySelector('figcaption');
    viewer.querySelector('.lb-close').addEventListener('click', function () { viewer.close(); });
    viewer.querySelector('.lb-prev').addEventListener('click', function () { show(at - 1); });
    viewer.querySelector('.lb-next').addEventListener('click', function () { show(at + 1); });
    viewer.addEventListener('click', function (e) { if (e.target === viewer || e.target.tagName === 'FIGURE') viewer.close(); });
    viewer.addEventListener('keydown', function (e) {
      if (e.key === 'ArrowLeft') show(at - 1);
      else if (e.key === 'ArrowRight') show(at + 1);
    });
    var x0 = null;
    viewer.addEventListener('touchstart', function (e) { x0 = e.touches[0].clientX; }, { passive: true });
    viewer.addEventListener('touchend', function (e) {
      if (x0 === null) return;
      var dx = e.changedTouches[0].clientX - x0; x0 = null;
      if (Math.abs(dx) > 50) show(at + (dx < 0 ? 1 : -1));
    });
  }
  function show(i) {
    if (!group.length) return;
    at = (i + group.length) % group.length;
    var a = group[at];
    viewImg.src = a.getAttribute('href');
    viewCap.textContent = (a.getAttribute('data-caption') || '') + (group.length > 1 ? '  ·  ' + (at + 1) + ' of ' + group.length : '');
    viewer.classList.toggle('single', group.length < 2);
  }
  document.addEventListener('click', function (event) {
    var a = event.target.closest && event.target.closest('a[data-lightbox]');
    if (!a || event.ctrlKey || event.metaKey || event.shiftKey || event.button === 1) return;
    event.preventDefault();
    event.stopPropagation();
    ensureViewer();
    var name = a.getAttribute('data-lightbox');
    group = Array.prototype.filter.call(document.querySelectorAll('a[data-lightbox]'), function (x) { return x.getAttribute('data-lightbox') === name; });
    show(group.indexOf(a));
    if (!viewer.open) viewer.showModal();
  }, true);
})();
