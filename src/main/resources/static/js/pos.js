/*
 * Store POS: the till (items, cart, payment, sales on hold) and small helpers of the shift and stock dialogs.
 * Money is kept in whole centavos and quantities in thousandths, so totals match the server to the centavo.
 * The server prices and checks everything again; what is shown here is only for the cashier.
 */
(function () {
  'use strict';
  function $(id) { return document.getElementById(id); }
  function el(tag, cls, text) { var e = document.createElement(tag); if (cls) e.className = cls; if (text != null) e.textContent = text; return e; }
  var fmt = new Intl.NumberFormat('en-PH', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  function money(c) { return fmt.format(c / 100); }
  function peso(c) { return (c < 0 ? '-₱' : '₱') + money(Math.abs(c)); }
  /** "1,234.5" → 123450; null when it is not an amount with at most 2 decimals. */
  function fixed(v, places) {
    var s = String(v == null ? '' : v).replace(/[,\s₱]/g, '');
    var m = /^(\d{0,9})(?:\.(\d*))?$/.exec(s);
    if (!m || (!m[1] && !m[2]) || (m[2] || '').length > places) return null;
    return parseInt((m[1] || '0') + ((m[2] || '') + '000').slice(0, places), 10);
  }
  function cents(v) { return fixed(v, 2); }
  function milli(v) { return fixed(v, 3); }
  function qtyText(q) { return String(q / 1000); }
  function plain(c) { return Math.floor(c / 100) + '.' + ('0' + (c % 100)).slice(-2); }
  function newKey() {
    if (window.crypto && crypto.randomUUID) return crypto.randomUUID();
    return Date.now().toString(36) + '-' + Math.random().toString(36).slice(2) + Math.random().toString(36).slice(2);
  }

  function till(root) {
    var items = new Map(), byCode = new Map(), customers = [], categories = {}, category = null, maxDiscount = parseFloat(root.dataset.max) || 0;
    var supervisor = root.dataset.supervisor === 'true', storeKey = 'cbm.pos.' + root.dataset.shift, busy = false, loaded = false;
    var cart = fresh();

    function fresh() { return { key: newKey(), lines: [], customer: null, discount: 0, reason: '', ref: '', holdId: null, unsure: false }; }
    function save() { try { localStorage.setItem(storeKey, JSON.stringify(cart)); } catch (ignore) {} }
    try {
      var old = JSON.parse(localStorage.getItem(storeKey) || 'null');
      if (old && old.key && Array.isArray(old.lines)) cart = old;
    } catch (ignore) {}

    var toastTimer;
    function toast(msg) { var t = $('posToast'); t.textContent = msg; t.hidden = false; clearTimeout(toastTimer); toastTimer = setTimeout(function () { t.hidden = true; }, 4500); }

    /** Server errors come back as { error, approval }. "lost" = we don't know whether it was saved. */
    function call(path, body) {
      var h = { 'Accept': 'application/json' }, c = window.CBM && window.CBM.csrf && window.CBM.csrf();
      if (body !== undefined) { h['Content-Type'] = 'application/json'; if (c) h[c.header] = c.token; }
      return fetch(path, { method: body === undefined ? 'GET' : 'POST', headers: h, credentials: 'same-origin', body: body === undefined ? undefined : JSON.stringify(body) })
        .catch(function () { throw { lost: true, error: 'No connection to the server.' }; })
        .then(function (r) {
          if (r.redirected && /\/login/.test(r.url)) throw { lost: false, error: 'You have been signed out. Sign in again; your cart is kept.' };
          return r.json().catch(function () { throw { lost: r.status >= 500 || r.ok, error: r.status === 403 ? 'Your session has changed. Refresh the page; your cart is kept.' : 'The server did not answer properly.' }; })
            .then(function (j) { if (!r.ok) throw { lost: r.status >= 500, error: j.error && j.message ? j.message : j.error || 'Something went wrong.', approval: !!j.approval }; return j; });
        });
    }

    // ------------------------------------------------------------------ catalog
    function load(quiet) {
      return call('/POS/api/catalog').then(function (d) {
        items.clear(); byCode.clear();
        d.items.forEach(function (i) {
          i.price = Math.round(i.price * 100); i.contractorPrice = Math.round(i.contractorPrice * 100); i.stock = Math.round(i.stock * 1000);
          i.find = (i.name + ' ' + i.code + ' ' + (i.barcode || '')).toLowerCase();
          items.set(i.id, i); byCode.set(i.code.toLowerCase(), i);
        });
        d.items.forEach(function (i) { if (i.barcode) byCode.set(i.barcode.toLowerCase(), i); });
        customers = d.customers; categories = d.categories; $('posHeld').textContent = d.held; loaded = true;
        if (cart.customer) cart.customer = customers.filter(function (c) { return c.id === cart.customer.id; })[0] || null;
        var gone = cart.lines.filter(function (l) { return !items.has(l.id); });
        if (gone.length && !cart.unsure) { cart.lines = cart.lines.filter(function (l) { return items.has(l.id); }); toast(gone.length + ' item(s) no longer for sale were removed from the cart.'); }
        chips(); grid(); draw();
      }).catch(function (e) { if (!quiet) { $('posItems').replaceChildren(el('p', 'text-danger', e.error)); } });
    }

    function chips() {
      var box = $('posChips'), used = new Set();
      items.forEach(function (i) { if (i.category) used.add(i.category); });
      box.replaceChildren();
      if (!used.size) return;
      function chip(id, name) {
        var b = el('button', 'pos-chip' + (category === id ? ' active' : ''), name); b.type = 'button'; b.setAttribute('aria-pressed', category === id);
        b.addEventListener('click', function () { category = id; chips(); grid(); }); box.appendChild(b);
      }
      chip(null, 'All');
      Object.keys(categories).forEach(function (k) { if (used.has(+k)) chip(+k, categories[k]); });
    }

    function priceOf(i) { return cart.customer && cart.customer.contractor ? i.contractorPrice : i.price; }
    function inCart(id) { return cart.lines.reduce(function (n, l) { return l.id === id ? n + l.qty : n; }, 0); }

    function matches() {
      var words = $('posSearch').value.trim().toLowerCase().replace(/^\d+(\.\d+)?\*/, '').split(/\s+/).filter(Boolean), out = [];
      items.forEach(function (i) {
        if (category !== null && i.category !== category && !words.length) return;
        if (words.every(function (w) { return i.find.indexOf(w) >= 0; })) out.push(i);
      });
      return out;
    }
    function grid() {
      var box = $('posItems'), list = matches(), max = 60;
      box.replaceChildren();
      if (!loaded) return;
      if (!list.length) { box.appendChild(el('p', 'text-muted', items.size ? 'No item found.' : 'No items have a price yet. A supervisor sets them in Products and prices.')); return; }
      list.slice(0, max).forEach(function (i) {
        var left = i.stock - inCart(i.id), b = el('button', 'pos-item' + (left <= 0 ? ' out' : '')); b.type = 'button'; b.dataset.item = i.id;
        b.appendChild(el('span', 'pos-item-name', i.name)); b.appendChild(el('span', 'pos-item-code', i.code));
        var foot = el('span', 'pos-item-foot'); foot.appendChild(el('b', null, peso(priceOf(i)))); foot.appendChild(el('span', null, left <= 0 ? 'None left' : qtyText(left) + ' ' + i.unit)); b.appendChild(foot);
        box.appendChild(b);
      });
      if (list.length > max) box.appendChild(el('p', 'text-muted pos-more', (list.length - max) + ' more. Type to narrow it down.'));
    }

    // ------------------------------------------------------------------ cart
    function editable() {
      if (!cart.unsure) return true;
      toast('The last payment was not confirmed. Press Pay again to finish it before changing the cart.');
      return false;
    }
    function add(i, qty) {
      if (!editable()) return;
      var l = cart.lines.filter(function (x) { return x.id === i.id; })[0], want = (l ? l.qty : 0) + qty;
      if (want > i.stock) { toast(i.name + ': only ' + qtyText(i.stock) + ' ' + i.unit + ' in the store.'); return; }
      if (!i.decimal && want % 1000) { toast(i.name + ' is sold in whole ' + i.unit + ' only.'); return; }
      if (l) l.qty = want; else cart.lines.push({ id: i.id, qty: want, discount: 0 });
      draw(); grid();
      var last = $('posLines').querySelector('[data-line="' + i.id + '"]'); if (last) last.scrollIntoView({ block: 'nearest' });
    }
    function gross(l) { return Math.floor((priceOf(items.get(l.id)) * l.qty + 500) / 1000); }
    function totals() {
      var sub = 0, disc = 0;
      cart.lines.forEach(function (l) { if (!items.has(l.id)) return; var g = gross(l); sub += g; disc += Math.min(l.discount, g); });
      var order = Math.min(cart.discount, sub - disc);
      return { sub: sub, disc: disc + order, order: order, total: sub - disc - order };
    }
    function draw() {
      var box = $('posLines'), focus = document.activeElement && document.activeElement.closest && document.activeElement.closest('[data-line]') ? { line: document.activeElement.closest('[data-line]').dataset.line, field: document.activeElement.dataset.field } : null;
      box.replaceChildren();
      if (!cart.lines.length) box.appendChild(el('p', 'pos-empty', 'Scan or tap an item to start.'));
      cart.lines.forEach(function (l) {
        var i = items.get(l.id); if (!i) return;
        var row = el('div', 'pos-line'); row.dataset.line = l.id;
        row.appendChild(el('div', 'pos-line-name', i.name));
        var rm = el('button', 'pos-x', '×'); rm.type = 'button'; rm.dataset.remove = l.id; rm.setAttribute('aria-label', 'Remove ' + i.name); row.appendChild(rm);
        var q = el('div', 'pos-qty');
        [['-', 'Less'], ['+', 'More']].forEach(function (s, n) {
          var b = el('button', null, n ? '+' : '−'); b.type = 'button'; b.dataset.step = s[0]; b.setAttribute('aria-label', s[1] + ' ' + i.name); q.appendChild(b);
          if (!n) { var inp = el('input', 'form-control'); inp.value = qtyText(l.qty); inp.inputMode = 'decimal'; inp.dataset.field = 'qty'; inp.setAttribute('aria-label', 'Quantity of ' + i.name); q.appendChild(inp); }
        });
        row.appendChild(q);
        row.appendChild(el('div', 'pos-line-price', i.unit + ' × ' + money(priceOf(i))));
        row.appendChild(el('div', 'pos-line-amt', money(gross(l) - Math.min(l.discount, gross(l)))));
        var d = el('label', 'pos-line-disc', 'Discount ₱'); var di = el('input', 'form-control'); di.value = l.discount ? plain(l.discount) : ''; di.inputMode = 'decimal'; di.placeholder = '0'; di.dataset.field = 'disc'; di.setAttribute('aria-label', 'Discount on ' + i.name); d.appendChild(di); row.appendChild(d);
        box.appendChild(row);
      });
      var t = totals();
      $('posSubtotal').textContent = money(t.sub); $('posDiscounts').textContent = t.disc ? '−' + money(t.disc) : '0.00'; $('posTotal').textContent = peso(t.total);
      $('posPay').disabled = !cart.lines.length; $('posHold').disabled = !cart.lines.length;
      $('posPay').textContent = cart.unsure ? 'Pay (check again)' : 'Pay';
      var c = cart.customer;
      $('posCustomerName').textContent = c ? c.name : 'Walk-in customer';
      $('posCustomerInfo').textContent = c ? (c.contractor ? 'Contractor price' : 'Regular price') + (c.limit > 0 ? ' · can charge ' + peso(Math.max(0, Math.round((c.limit - c.balance) * 100))) : '') : 'Regular price';
      if (focus) { var f = box.querySelector('[data-line="' + focus.line + '"] [data-field="' + focus.field + '"]'); if (f) f.focus(); }
      save();
    }
    function setQty(l, q) {
      var i = items.get(l.id);
      if (q === null || q <= 0) { toast('Enter a quantity with at most 3 decimals.'); return; }
      if (!i.decimal && q % 1000) { toast(i.name + ' is sold in whole ' + i.unit + ' only.'); return; }
      if (q > i.stock) { toast(i.name + ': only ' + qtyText(i.stock) + ' ' + i.unit + ' in the store.'); return; }
      l.qty = q;
    }
    function lineOf(node) { var r = node.closest('[data-line]'); return r && cart.lines.filter(function (x) { return x.id === +r.dataset.line; })[0]; }

    $('posItems').addEventListener('click', function (e) { var b = e.target.closest('[data-item]'); if (b) add(items.get(+b.dataset.item), 1000); });
    $('posLines').addEventListener('click', function (e) {
      var x = e.target.closest('[data-remove]'), s = e.target.closest('[data-step]'); if (!x && !s) return;
      if (!editable()) return;
      var l = lineOf(e.target); if (!l) return;
      if (x || (s.dataset.step === '-' && l.qty <= 1000)) cart.lines.splice(cart.lines.indexOf(l), 1);
      else setQty(l, l.qty + (s.dataset.step === '+' ? 1000 : -1000));
      draw(); grid();
    });
    $('posLines').addEventListener('change', function (e) {
      var l = lineOf(e.target); if (!l) return;
      if (editable()) {
        if (e.target.dataset.field === 'qty') setQty(l, milli(e.target.value));
        else { var d = e.target.value.trim() === '' ? 0 : cents(e.target.value); if (d === null) toast('Check the discount.'); else if (d > gross(l)) toast('The discount is more than the price.'); else l.discount = d; }
      }
      draw(); grid();
    });
    $('posLines').addEventListener('keydown', function (e) { if (e.key === 'Enter') { e.preventDefault(); e.target.blur(); $('posSearch').focus(); } });

    $('posSearch').addEventListener('input', grid);
    $('posSearch').addEventListener('keydown', function (e) {
      if (e.key !== 'Enter') return;
      e.preventDefault();
      var v = this.value.trim(), m = /^(\d+(?:\.\d+)?)\*(.+)$/.exec(v), qty = 1000; // 3*code = three of them
      if (!v || !loaded) return;
      if (m) { qty = milli(m[1]); v = m[2].trim(); }
      var i = byCode.get(v.toLowerCase()), list;
      if (!i) { list = matches(); if (list.length === 1) i = list[0]; }
      if (!i) { toast(list.length ? 'Several items match. Tap the right one.' : 'No item has the code ' + v + '.'); this.select(); return; }
      if (!qty) { toast('Check the quantity.'); return; }
      this.value = ''; add(i, qty); grid();
    });

    $('posClear').addEventListener('click', function () {
      if (!cart.lines.length && !cart.customer) return;
      window.CBM.confirm({ title: 'Clear the cart?', message: cart.unsure ? 'The last payment was not confirmed. Check Store sales first: it may already be saved.' : 'All items will be removed.', ok: 'Clear' }).then(function (yes) { if (yes) { cart = fresh(); draw(); grid(); $('posSearch').focus(); } });
    });

    // ------------------------------------------------------------------ customer
    function pickList() {
      var q = $('pcSearch').value.trim().toLowerCase(), box = $('pcList'); box.replaceChildren();
      function opt(c) {
        var b = el('button', 'pos-pick'); b.type = 'button'; b.appendChild(el('b', null, c ? c.name : 'Walk-in customer'));
        b.appendChild(el('small', null, c ? [c.phone, c.contractor ? 'Contractor' : '', c.balance > 0 ? 'Owes ' + peso(Math.round(c.balance * 100)) : ''].filter(Boolean).join(' · ') : 'Regular price'));
        b.addEventListener('click', function () { choose(c); }); box.appendChild(b);
      }
      opt(null);
      customers.filter(function (c) { return !q || (c.name + ' ' + (c.phone || '')).toLowerCase().indexOf(q) >= 0; }).slice(0, 30).forEach(opt);
    }
    function choose(c) { cart.customer = c; $('posCustomerDialog').close(); draw(); grid(); $('posSearch').focus(); }
    $('posCustomer').addEventListener('click', function () { if (!editable()) return; $('pcSearch').value = ''; pickList(); window.CBM.openDialog('posCustomerDialog'); });
    $('pcSearch').addEventListener('input', pickList);
    $('pcNew').addEventListener('submit', function (e) {
      e.preventDefault(); var f = this; if (busy) return; busy = true;
      call('/POS/api/customers', { name: f.elements.name.value, phone: f.elements.phone.value, tin: f.elements.tin.value, address: f.elements.address.value })
        .then(function (c) { customers.push(c); f.reset(); choose(c); }).catch(function (x) { toast(x.error); }).finally(function () { busy = false; });
    });

    // ------------------------------------------------------------------ discount
    $('posDiscount').addEventListener('click', function () {
      if (!cart.lines.length || !editable()) return;
      $('pd1').value = cart.discount ? plain(cart.discount) : ''; $('pdForm').querySelector('[value=peso]').checked = true;
      if (cart.reason) $('pd2').value = cart.reason; $('pd3').value = cart.ref || ''; window.CBM.openDialog('posDiscountDialog');
    });
    $('pdForm').addEventListener('submit', function (e) {
      e.preventDefault();
      var v = cents($('pd1').value), t = totals(), base = t.total + t.order;
      if (v === null) { toast('Enter the discount, e.g. 50 or 5.'); return; }
      if (this.querySelector('[name=pdKind]:checked').value === 'pct') v = Math.floor((base * v + 5000) / 10000);
      if (v >= base && v > 0) { toast('The discount is more than the total.'); return; }
      cart.discount = v; cart.reason = $('pd2').value; cart.ref = $('pd3').value.trim(); $('posDiscountDialog').close(); draw();
    });
    $('pdRemove').addEventListener('click', function () { cart.discount = 0; cart.reason = ''; cart.ref = ''; $('posDiscountDialog').close(); draw(); });

    // ------------------------------------------------------------------ payment
    function payRow(method, amount) {
      var r = $('ppRow').content.firstElementChild.cloneNode(true); $('ppRows').appendChild(r);
      r.querySelector('select').value = method; if (amount) r.children[1].value = plain(amount); rowSync(r); return r;
    }
    function rowSync(r) { var m = r.querySelector('select').value; r.children[2].hidden = m === 'CASH' || m === 'ACCOUNT'; }
    function rows() { return [].map.call($('ppRows').children, function (r) { return { row: r, method: r.querySelector('select').value, text: r.children[1].value.trim(), amount: cents(r.children[1].value), ref: r.children[2].value.trim() }; }); }
    function paySync() {
      var t = totals().total, cash = 0, other = 0;
      rows().forEach(function (p) { if (p.amount) { if (p.method === 'CASH') cash += p.amount; else other += p.amount; } });
      var diff = cash + other - t, box = $('ppChange');
      box.className = 'pos-change' + (diff < 0 ? ' short' : '');
      box.textContent = other > t ? 'Only cash can be more than the total.' : diff < 0 ? 'Still to pay: ' + peso(-diff) : 'Change: ' + peso(diff);
      $('ppSubmit').disabled = busy || diff < 0 || other > t;
      var q = $('ppQuick'); q.replaceChildren();
      var need = t - other, seen = {};
      if (need > 0) [need].concat([10000, 50000, 100000].map(function (n) { return Math.ceil(need / n) * n; })).forEach(function (v) {
        if (seen[v]) return; seen[v] = 1;
        var b = el('button', 'btn btn-sm btn-outline', v === need ? 'Exact' : peso(v)); b.type = 'button';
        b.addEventListener('click', function () { var c = rows().filter(function (p) { return p.method === 'CASH'; })[0]; (c ? c.row : payRow('CASH')).children[1].value = plain(v); paySync(); }); q.appendChild(b);
      });
    }
    function needApproval() { var t = totals(); return !supervisor && t.disc * 100 > t.sub * maxDiscount + 1e-6; }
    function openPay() {
      if (!cart.lines.length || $('posPayDialog').open) return;
      var t = totals(); if (t.total <= 0) { toast('The total must be more than zero.'); return; }
      $('ppRows').replaceChildren(); payRow('CASH'); $('ppDue').textContent = peso(t.total); $('ppError').hidden = true; $('ppInvoice').value = ''; $('ppNote').value = '';
      $('ppApproval').hidden = !needApproval(); if ($('pin_pay')) $('pin_pay').value = '';
      paySync(); $('posPayDialog').showModal(); $('ppRows').querySelector('input').focus();
    }
    $('posPay').addEventListener('click', openPay);
    $('ppAdd').addEventListener('click', function () {
      var left = totals().total - rows().reduce(function (n, p) { return n + (p.amount || 0); }, 0);
      payRow('GCASH', Math.max(0, left)).children[1].focus(); paySync();
    });
    $('ppRows').addEventListener('input', paySync);
    $('ppRows').addEventListener('change', function (e) {
      var r = e.target.closest('.pos-pay-row');
      if (e.target.tagName === 'SELECT') {
        rowSync(r);
        if (e.target.value !== 'CASH' && !r.children[1].value) { var others = rows().reduce(function (n, p) { return n + (p.row === r ? 0 : p.amount || 0); }, 0); r.children[1].value = plain(Math.max(0, totals().total - others)); }
      }
      paySync();
    });
    $('ppRows').addEventListener('click', function (e) { if (e.target.closest('button') && $('ppRows').children.length > 1) { e.target.closest('.pos-pay-row').remove(); paySync(); } });

    function payError(m) { $('ppError').textContent = m; $('ppError').hidden = false; }
    $('ppForm').addEventListener('submit', function (e) {
      e.preventDefault();
      if (busy) return;
      var t = totals(), ps = rows();
      if (ps.some(function (p) { return p.text && p.amount === null; })) { payError('Check the amounts.'); return; }
      var pin = $('pin_pay'), ap = $('ap_pay'), expected = plain(t.total);
      var body = {
        key: cart.key, customerId: cart.customer ? cart.customer.id : null, holdId: cart.holdId, expectedTotal: expected,
        lines: cart.lines.map(function (l) { return { materialId: l.id, qty: qtyText(l.qty), discount: plain(Math.min(l.discount, gross(l))) }; }),
        discount: plain(t.order), discountReason: cart.reason || null, discountRef: cart.ref || null,
        payments: ps.filter(function (p) { return p.amount; }).map(function (p) { return { method: p.method, amount: plain(p.amount), reference: p.ref || null }; }),
        invoiceNo: $('ppInvoice').value.trim() || null, note: $('ppNote').value.trim() || null,
        approverId: ap && pin && pin.value ? +ap.value : null, pin: pin && pin.value ? pin.value : null
      };
      busy = true; $('ppError').hidden = true; $('ppSubmit').classList.add('is-busy'); $('ppSubmit').disabled = true;
      // Until the answer arrives we don't know whether it was saved. Sending the same key again never sells twice.
      cart.unsure = true; save();
      call('/POS/api/checkout', body).then(function (s) {
        cart.lines.forEach(function (l) { var i = items.get(l.id); if (i) i.stock -= l.qty; });
        cart = fresh(); $('posPayDialog').close(); draw(); grid();
        $('pnNo').textContent = s.number; $('pnChange').textContent = peso(Math.round(s.change * 100)); $('pnPrint').href = '/POS/Sales/' + s.id + '/receipt';
        $('posDoneDialog').showModal(); $('pnPrint').focus();
        document.dispatchEvent(new CustomEvent('app:data-changed'));
        load(true);
      }).catch(function (x) {
        if (!x || !x.error) x = { lost: true, error: 'Something went wrong.' };
        cart.unsure = !!x.lost; save(); draw();
        if (x.approval) $('ppApproval').hidden = false;
        if (pin) pin.value = '';
        payError(x.error + (x.lost ? ' Press “Complete sale” again. It will not be charged twice.' : ''));
      }).finally(function () { busy = false; $('ppSubmit').classList.remove('is-busy'); paySync(); });
    });
    $('pnNew').addEventListener('click', function () { $('posDoneDialog').close(); });
    $('posDoneDialog').addEventListener('close', function () { $('posSearch').value = ''; grid(); $('posSearch').focus(); });

    // ------------------------------------------------------------------ on hold
    function hold() {
      if (!cart.lines.length || busy || !editable()) return;
      var previous = cart.holdId; busy = true;
      var label = (cart.customer ? cart.customer.name : 'Walk-in') + ' · ' + cart.lines.length + ' item(s) · ' + peso(totals().total);
      var copy = { lines: cart.lines, customer: cart.customer, discount: cart.discount, reason: cart.reason, ref: cart.ref };
      call('/POS/api/holds', { label: label, cart: JSON.stringify(copy) }).then(function (r) {
        cart = fresh(); draw(); grid(); $('posHeld').textContent = r.held; toast('Sale put on hold.'); $('posSearch').focus();
        if (previous) return call('/POS/api/holds/' + previous + '/delete', {}).then(function (d) { $('posHeld').textContent = d.held; });
      }).catch(function (x) { toast(x.error); }).finally(function () { busy = false; });
    }
    $('posHold').addEventListener('click', hold);
    $('posHolds').addEventListener('click', function () {
      call('/POS/api/holds').then(function (list) {
        var box = $('phList'); box.replaceChildren(); $('posHeld').textContent = list.length;
        if (!list.length) box.appendChild(el('p', 'text-muted', 'Nothing on hold.'));
        list.forEach(function (h) {
          var r = el('div', 'pos-held'), b = el('button', 'pos-pick'); b.type = 'button'; b.appendChild(el('b', null, h.label)); b.appendChild(el('small', null, (h.createdBy || '') + ' · ' + String(h.createdAt).replace('T', ' ').slice(0, 16)));
          b.addEventListener('click', function () {
            if (cart.lines.length) { toast('Finish, hold or clear the current cart first.'); $('posHoldDialog').close(); return; }
            var c; try { c = JSON.parse(h.cart); } catch (x) { toast('This sale can no longer be opened.'); return; }
            cart = Object.assign(fresh(), c, { holdId: h.id }); $('posHoldDialog').close(); load(true).then(function () { draw(); grid(); });
          });
          var x = el('button', 'pos-x', '×'); x.type = 'button'; x.setAttribute('aria-label', 'Delete ' + h.label);
          x.addEventListener('click', function () { call('/POS/api/holds/' + h.id + '/delete', {}).then(function (d) { r.remove(); $('posHeld').textContent = d.held; if (cart.holdId === h.id) { cart.holdId = null; save(); } }).catch(function (y) { toast(y.error); }); });
          r.appendChild(b); r.appendChild(x); box.appendChild(r);
        });
        window.CBM.openDialog('posHoldDialog');
      }).catch(function (x) { toast(x.error); });
    });

    // ------------------------------------------------------------------ keyboard; a scanner types fast and ends with Enter
    function keys(e) {
      if (!root.isConnected) { document.removeEventListener('keydown', keys); return; }
      if (document.querySelector('dialog[open]')) return;
      if (e.key === 'F2') { e.preventDefault(); $('posSearch').focus(); $('posSearch').select(); }
      else if (e.key === 'F8') { e.preventDefault(); hold(); }
      else if (e.key === 'F9') { e.preventDefault(); openPay(); }
      else if (e.key.length === 1 && !e.ctrlKey && !e.altKey && !e.metaKey && !/^(INPUT|SELECT|TEXTAREA)$/.test((document.activeElement || {}).tagName || '') && !(e.key === ' ' && document.activeElement && document.activeElement.tagName === 'BUTTON')) $('posSearch').focus();
    }
    document.addEventListener('keydown', keys);
    var timer = setInterval(function () { if (!root.isConnected) clearInterval(timer); else if (!busy && !document.hidden && !document.querySelector('dialog[open]') && !(document.activeElement && document.activeElement.closest('[data-line]'))) load(true); }, 180000);

    load().then(function () { if (cart.unsure) toast('The last payment was not confirmed. Press Pay again to finish it.'); });
    $('posSearch').focus();
  }

  // ------------------------------------------------------------------ shift and stock dialogs
  document.addEventListener('change', function (e) {
    var t = e.target;
    if (!t.matches) return;
    if (t.matches('[data-pos-kind]')) {
      var f = t.closest('form'); f.querySelector('[data-pos-expense]').hidden = t.value !== 'EXPENSE'; f.querySelector('[data-pos-out]').hidden = t.value === 'IN';
      f.elements.accountId.required = t.value === 'EXPENSE';
    }
    if (t.matches('[data-pos-reason]')) { var c = t.closest('form').querySelector('[data-pos-cost]'); c.hidden = t.value !== 'OPENING'; c.querySelector('input').required = t.value === 'OPENING'; }
  });
  document.addEventListener('input', function (e) {
    var f = e.target.closest && e.target.closest('[data-pos-count]');
    if (!f) return;
    var sum = 0;
    f.querySelectorAll('[data-value]').forEach(function (i) { var c = cents(i.value); if (c) sum += c * +i.dataset.value; });
    f.querySelector('[data-pos-counted]').textContent = peso(sum);
  });
  // a scanner ends with Enter: don't let it submit the price form
  document.addEventListener('keydown', function (e) { if (e.key === 'Enter' && e.target.matches && e.target.matches('[data-no-enter]')) e.preventDefault(); });

  function init() { var root = $('pos'); if (root && !root.dataset.ready) { root.dataset.ready = '1'; till(root); } }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init); else init();
  document.addEventListener('app:navigated', init);
})();
