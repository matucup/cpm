{
  'use strict';
  const $ = (id) => document.getElementById(id);

  // ---------------------------------------------------------------- pembantu

  /** Membuat elemen. Teks selalu masuk sebagai node teks, tidak pernah sebagai HTML. */
  const h = (tag, props, ...kids) => {
    const e = document.createElement(tag);
    for (const [k, v] of Object.entries(props || {})) {
      if (v == null || v === false) continue;
      if (k === 'style') for (const [p, x] of Object.entries(v)) e.style.setProperty(p, x);
      else if (k.startsWith('on')) e.addEventListener(k.slice(2), v);
      else e.setAttribute(k, v === true ? '' : v);
    }
    e.append(...kids.flat(2).filter((x) => x != null && x !== false && x !== ''));
    return e;
  };
  /** Mengganti seluruh isi elemen; bagian yang kosong dilewati. */
  const fill = (box, ...kids) => box.replaceChildren(...kids.flat().filter((x) => x != null && x !== false && x !== ''));
  const number = new Intl.NumberFormat('id-ID', { maximumFractionDigits: 1 });
  const num = (v) => number.format(v);
  const size = (bytes) => `${num(bytes / 1e9)} GB`;
  const MAX_BYTES = 200 * 1048576;
  const FIRST_ROWS = 150;
  const POLL = 1000;

  /** Laporan yang ditampilkan: dari server, atau ditanam di laporan mandiri. */
  let report = null;
  let job = null;
  let version = 0;
  let engine = null;
  let selected = null;
  const expanded = new Set();

  // ---------------------------------------------------------------- komunikasi dengan server

  const call = async (path, params, options) => {
    let r;
    try {
      r = await fetch(`${path}?${new URLSearchParams(params || {})}`, options);
    } catch {
      throw new Error('Aplikasi tidak merespons. Pastikan jendela Cek BA masih terbuka.');
    }
    const body = await r.json().catch(() => ({}));
    if (!r.ok) throw new Error(body.error || `Server menjawab ${r.status}.`);
    return body;
  };

  const fail = (e) => {
    $('message').textContent = e.message;
    $('message').hidden = false;
  };

  const guard = (action) => async (...args) => {
    $('message').hidden = true;
    try {
      await action(...args);
    } catch (e) {
      fail(e);
    }
  };

  const open = guard(async (file) => {
    if (file.size > MAX_BYTES) throw new Error(`${file.name} berukuran ${num(file.size / 1048576)} MB; batasnya ${MAX_BYTES / 1048576} MB.`);
    const picked = $('model');
    const { id } = await call('/api/dokumen', { nama: file.name, halaman: $('range').value, model: picked ? picked.value : '' },
      { method: 'POST', body: file });
    job = id;
    version = 0;
    report = null;
    expanded.clear();
    close();
    $('start').hidden = true;
    $('bar').hidden = false;
    $('result').hidden = true;
    $('file-name').textContent = file.name;
    $('file-source').textContent = '';
    scrollTo(0, 0);
    watch(id);
  });

  const watch = async (id) => {
    while (job === id) {
      let view;
      try {
        view = await call('/api/dokumen', { id, versi: version });
      } catch (e) {
        if (job === id) fail(e);
        return;
      }
      if (job !== id) return;
      accept(view);
      if (view.state !== 'QUEUED' && view.state !== 'RUNNING') return;
      await new Promise((done) => setTimeout(done, POLL));
    }
  };

  const accept = (view) => {
    progress(view);
    if (view.report) {
      version = view.version;
      report = view.report;
      show(view.state);
    } else if (report) {
      headline(view.state);
    }
    if (view.state === 'FAILED') fail(new Error(view.error));
  };

  const download = (path) => {
    const a = h('a', { href: `${path}?id=${job}`, download: '' });
    a.click();
  };

  // ---------------------------------------------------------------- kemajuan

  const duration = (seconds) => (seconds < 90 ? `${Math.max(5, Math.round(seconds / 5) * 5)} detik`
    : seconds < 5400 ? `${Math.round(seconds / 60)} menit` : `${num(seconds / 3600)} jam`);

  const progress = (view) => {
    const active = view.state === 'QUEUED' || view.state === 'RUNNING';
    $('work').hidden = !active;
    for (const id of ['excel', 'html']) $(id).disabled = active;
    if (!active) return;
    $('work-now').textContent = view.state === 'QUEUED' ? 'Menunggu dokumen sebelumnya selesai dibaca.' : view.steps.at(-1) || 'Membuka dokumen.';
    const known = view.total > 0;
    const part = known ? view.done / view.total : 0;
    $('meter').classList.toggle('unknown', !known);
    $('meter').setAttribute('aria-valuenow', Math.round(100 * part));
    $('meter-fill').style.width = known ? `${100 * part}%` : '';
    const left = part > 0.03 && view.seconds > 8 ? (view.seconds / part) * (1 - part) : 0;
    $('work-eta').textContent = known
      ? `${num(view.done)} dari ${num(view.total)} sel terbaca${left > 0 ? `, sisa sekitar ${duration(left)}` : ''}. Hasil per halaman muncul di bawah begitu selesai.` : '';
    $('steps').replaceChildren(...view.steps.map((s) => h('li', {}, s)));
  };

  // ---------------------------------------------------------------- Qwen

  const SIZES = {
    'qwen3.5:2b': ['2,7 GB', 'Paling cepat, cukup untuk laptop biasa'],
    'qwen3.5:4b': ['3,3 GB', 'Lebih teliti, sekitar 2 kali lebih lama'],
    'qwen3.5:9b': ['6,6 GB', 'Paling teliti, butuh kartu grafis 8 GB'],
  };

  const checkEngine = async () => {
    try {
      engine = await call('/api/status');
    } catch {
      engine = null;
    }
    if (!$('start').hidden) renderEngine();
    const waiting = !engine || !engine.chosen || (engine.download && engine.download.active);
    setTimeout(checkEngine, waiting ? 2500 : 15000);
  };

  const renderEngine = () => {
    const box = $('engine');
    if (!engine) {
      box.replaceChildren();
      return;
    }
    const d = engine.download;
    const key = JSON.stringify([engine.running, engine.models.map((m) => m.name), engine.chosen, d && [d.model, d.active, d.error]]);
    if (d && d.active && box.dataset.key === key) {
      moveDownload(d);
      return;
    }
    if (box.dataset.key === key) return;
    box.dataset.key = key;
    const head = (css, text, ...more) => h('div', { class: 'engine-head' }, h('p', {}, h('span', { class: `dot ${css}` }), text), ...more);
    if (!engine.running) {
      box.replaceChildren(head('off', 'Qwen belum siap'),
        h('p', { class: 'quiet' }, 'PDF digital tetap bisa diperiksa sekarang. Untuk membaca hasil pindai dan foto:'),
        h('ol', { class: 'quiet' }, h('li', {}, 'Pasang Ollama dari ollama.com/download, lalu jalankan.'),
          h('li', {}, 'Kembali ke halaman ini. Pilihan model Qwen akan muncul sendiri.')));
      return;
    }
    if (d && d.active) {
      box.replaceChildren(head('off', `Mengunduh ${d.model}`), h('div', { class: 'meter', id: 'pull-meter' }, h('i', { id: 'pull-fill' })),
        h('p', { class: 'quiet', id: 'pull-text' }));
      moveDownload(d);
      return;
    }
    const problem = d && d.error ? h('p', { class: 'warnline' }, `Unduhan ${d.model} gagal. ${d.error}`) : null;
    if (!engine.chosen) {
      fill(box, head('off', 'Tinggal mengunduh Qwen'),
        h('p', { class: 'quiet' }, 'Dibutuhkan sekali saja, hanya untuk membaca hasil pindai dan foto.'), problem, choices());
      return;
    }
    const select = h('select', { id: 'model' }, engine.models.map((m) => h('option', { value: m.name, selected: m.name === engine.chosen },
      `${m.name} (${size(m.bytes)})`)));
    fill(box, head('on', 'Qwen siap membaca hasil pindai', h('label', {}, 'Model ', select)),
      !engine.local && h('p', { class: 'warnline' }, `Ollama berjalan di komputer lain (${engine.address}). Gambar halaman akan dikirim ke sana.`),
      problem);
  };

  const choices = () => {
    const pull = guard(async () => {
      const name = document.querySelector('input[name="pull"]:checked').value;
      engine = await call('/api/model', { nama: name }, { method: 'POST' });
      renderEngine();
    });
    return h('div', { class: 'models' }, engine.suggested.map((name, i) => h('label', {},
      h('input', { type: 'radio', name: 'pull', value: name, checked: i === 0 }),
      h('span', {}, name, ' ', h('small', {}, (SIZES[name] || [])[1])), h('small', {}, (SIZES[name] || [])[0]))),
    h('div', {}, h('button', { type: 'button', class: 'main', onclick: pull }, 'Unduh Qwen')));
  };

  const moveDownload = (d) => {
    const known = d.done >= 0;
    $('pull-meter').classList.toggle('unknown', !known);
    $('pull-fill').style.width = known ? `${100 * d.done}%` : '';
    $('pull-text').textContent = known ? `${num(100 * d.done)}% dari berkas yang sedang diunduh` : 'Menyiapkan unduhan';
  };

  // ---------------------------------------------------------------- hasil

  const wrongs = (t) => t.findings.filter((f) => f.kind !== 'ROUNDING');
  const total = (pick) => report.tables.reduce((s, t) => s + pick(t), 0);

  const show = (state) => {
    $('start').hidden = true;
    $('bar').hidden = false;
    $('result').hidden = false;
    $('controls').hidden = !job;
    $('print').hidden = !!job;
    document.title = `Cek BA: ${report.file}`;
    $('file-name').textContent = report.file;
    const scans = report.pages.filter((p) => p.scanned).length;
    $('file-source').textContent = `${num(report.pages.length)} halaman${scans ? `, ${num(scans)} pindaian` : ''}${report.model && scans ? `, dibaca ${report.model}` : ''}`;
    headline(state);
    figures();
    $('claims').replaceChildren(...report.claims.map((c) => h('li', { class: !c.match && 'bad' }, h('b', { 'aria-hidden': 'true' }, c.match ? '✓' : '✕'), h('span', {}, c.note), h('q', {}, c.text))));
    $('claims').hidden = report.claims.length === 0;
    $('notes').replaceChildren(...report.notes.map((x) => h('li', {}, x)));
    $('notes').hidden = report.notes.length === 0;
    renderFindings();
    renderTables();
    renderRules();
    renderPages();
    $('foot').textContent = `Diperiksa ${report.generatedAt.slice(0, 10)} pukul ${report.generatedAt.slice(11, 16).replace(':', '.')} oleh Cek BA ${report.version}. `
      + 'Angka dihitung ulang dengan rumus biasa, bukan oleh AI. Dugaan penyebab hanya petunjuk; keputusan tetap pada pemeriksa.';
    if (selected) mark();
  };

  const headline = (state) => {
    const running = state === 'QUEUED' || state === 'RUNNING';
    const checked = total((t) => t.checked);
    const wrong = total((t) => wrongs(t).length);
    const failed = total((t) => t.checked - t.matched);
    let title;
    let text;
    if (!report.tables.length) {
      title = running ? 'Mencari tabel progres' : 'Tidak ada tabel angka yang terbaca';
      text = running ? 'Hasil muncul di sini begitu satu tabel selesai dibaca.'
        : 'Aplikasi mengenali tabel dari garis-garisnya. Pastikan halaman lampirannya ikut diunggah dan garis tabelnya terlihat.';
    } else if (checked === 0) {
      title = 'Tabelnya terbaca, tetapi tidak ada hitungan untuk diperiksa';
      text = 'Tabel ini hanya memuat angka yang berdiri sendiri, misalnya volume terpasang tanpa volume kontrak atau total. Isinya tetap bisa diunduh ke Excel.';
    } else if (wrong === 0) {
      title = 'Semua hitungan cocok';
      text = `${num(checked)} hubungan hitung sudah diuji, dengan memperhitungkan pembulatan angka yang tercetak.`;
    } else {
      title = `${num(wrong)} angka perlu diperbaiki`;
      text = `${num(checked)} hubungan hitung diuji dan ${num(failed)} di antaranya tidak cocok. Satu angka yang salah bisa merusak beberapa hubungan sekaligus.`;
    }
    if (state === 'STOPPED') text += ' Pembacaan dihentikan, jadi halaman yang belum terbaca tidak ikut dinilai.';
    $('title').textContent = running && report.tables.length ? `Sementara: ${title.charAt(0).toLowerCase()}${title.slice(1)}` : title;
    $('headline').textContent = text;
  };

  const figures = () => {
    const tile = (label, value, note) => h('div', {}, h('dt', {}, label), h('dd', {}, value), note && h('p', {}, note));
    const checked = total((t) => t.checked);
    const blind = total((t) => t.blind);
    $('figures').replaceChildren(...[
      tile('Tabel', num(report.tables.length)),
      checked > 0 && tile('Hubungan hitung cocok', `${num(total((t) => t.matched))} dari ${num(checked)}`),
      blind > 0 && tile('Angka pindaian tanpa pembanding', num(blind), 'Tidak ikut rumus mana pun, jadi salah baca di sini tidak akan ketahuan. Cocokkan dengan mata; angkanya digarisbawahi titik-titik.'),
    ].filter(Boolean));
  };

  const TRUST = {
    CERTAIN: '',
    REREAD: 'Dibaca Qwen dua kali dengan hasil sama.',
    UNSURE: 'Baru sekali terbaca Qwen, atau hasil bacanya berbeda-beda. Cocokkan dulu dengan gambarnya.',
  };

  const label = (t) => (report.tables.length > 1 ? `Tabel ${t.id}, ` : '') + (t.pages.length > 1 ? `halaman ${t.pages[0]}–${t.pages.at(-1)}` : `halaman ${t.pages[0]}`);
  const rowName = (t, f) => (f.row < 0 ? 'Seluruh kolom' : t.rows[f.row].name);

  const renderFindings = () => {
    const parts = [];
    const small = [];
    for (const t of report.tables) {
      const groups = new Map();
      for (const f of t.findings) {
        if (f.kind === 'ROUNDING' || f.consequence) small.push([t, f]);
        else if (f.group) groups.set(f.group, [...(groups.get(f.group) || []), f]);
        else parts.push(single(t, f));
      }
      for (const list of groups.values()) parts.unshift(list.length > 1 ? grouped(t, list) : single(t, list[0]));
    }
    const active = report.tables.length > 0 && total((t) => t.checked) > 0;
    $('findings-section').hidden = !active;
    $('h-findings').textContent = parts.length || small.length ? 'Yang tidak cocok' : 'Hasil hitung ulang';
    fill($('findings'), parts.length || small.length ? parts : h('p', { class: 'allgood' }, 'Tidak ada selisih di luar pembulatan.'),
      small.length > 0 && minor(small));
  };

  const strip = (t, f) => {
    if (f.row < 0) return null;
    const source = job ? rowImage(t, f) : report.evidence[`${t.id}:${f.row}:${f.column}`];
    return source ? h('img', { class: 'strip', src: source, alt: `Potongan dokumen: ${rowName(t, f)}`, loading: 'lazy' }) : null;
  };

  const picture = (page, box) => `/api/gambar?${new URLSearchParams({ id: job, halaman: page, x0: box[0], y0: box[1], x1: box[2], y1: box[3] })}`;

  /** Hanya bagian baris yang ikut dihitung; seluruh baris terlalu lebar untuk terbaca. */
  const rowImage = (t, f) => {
    const r = t.rows[f.row];
    const own = f.cells.filter((c) => c.row === f.row).map((c) => c.column).concat(f.column);
    const from = Math.max(0, Math.min(...own) - 1);
    const boxes = r.cells.slice(from, Math.max(...own) + 2).filter(Boolean).map((c) => c.box);
    return picture(r.page, [Math.min(...boxes.map((b) => b[0])) - 4, Math.min(...boxes.map((b) => b[1])) - 5,
      Math.max(...boxes.map((b) => b[2])) + 4, Math.max(...boxes.map((b) => b[3])) + 5]);
  };

  const KIND = { LIMIT: 'Melewati batas', BROKEN: 'Galat Excel' };

  const values = (f) => h('div', { class: 'values' },
    h('div', { class: 'is' }, h('span', {}, 'Tertulis'), h('b', {}, f.written)),
    f.expected && h('div', {}, h('span', {}, f.kind === 'LIMIT' ? 'Batas' : 'Seharusnya'), h('b', {}, f.expected)),
    f.difference && h('div', {}, h('span', {}, 'Selisih'), h('b', {}, f.difference)));

  const jump = (t, f) => (f.row >= 0 ? h('button', { type: 'button', class: 'link', onclick: () => select(t.id, f.row, f.column, true) }, 'Lihat di tabel') : null);

  const single = (t, f) => h('article', { class: 'finding' },
    h('div', {}, h('h3', {}, rowName(t, f)), h('p', { class: 'where' }, `${KIND[f.kind] ? `${KIND[f.kind]}: ` : ''}${t.columns[f.column].title} · ${label(t)}`), values(f)),
    h('div', { class: 'why' }, strip(t, f), f.arithmetic && h('p', { class: 'sum' }, f.arithmetic), f.reason && h('p', {}, f.reason),
      f.kind === 'LIMIT' && !f.reason && h('p', {}, `${f.formula}.`), f.impact && h('p', {}, f.impact), TRUST[f.trust] && h('p', { class: 'warnline' }, TRUST[f.trust]),
      h('div', { class: 'tools' }, jump(t, f), f.evidence > 1 && h('span', {}, `Ditunjuk oleh ${num(f.evidence)} hubungan hitung`))));

  /** Kesalahan yang sama di banyak baris cukup dijelaskan sekali. */
  const grouped = (t, list) => h('article', { class: 'finding' },
    h('div', { class: 'finding-wide' }, h('h3', {}, `${num(list.length)} baris di kolom “${t.columns[list[0].column].title}” memakai rumus yang salah`),
      h('p', { class: 'where' }, label(t))),
    h('p', { class: 'finding-wide' }, list[0].reason),
    h('div', { class: 'finding-wide table-wrap' }, h('table', { class: 'plain finding-table' },
      h('thead', {}, h('tr', {}, ['Baris', 'Tertulis', 'Seharusnya', 'Selisih', 'Perhitungan'].map((x, i) => h('th', { scope: 'col', class: i > 0 && i < 4 && 'num' }, x)))),
      h('tbody', {}, list.map((f) => h('tr', {}, h('td', {}, f.row >= 0 ? h('button', { type: 'button', class: 'link', onclick: () => select(t.id, f.row, f.column, true) }, rowName(t, f)) : rowName(t, f)),
        h('td', { class: 'num' }, f.written), h('td', { class: 'num' }, h('b', {}, f.expected)), h('td', { class: 'num' }, f.difference), h('td', {}, f.arithmetic)))))));

  const minor = (list) => h('details', { class: 'rules' }, h('summary', {}, `${num(list.length)} selisih turunan atau pembulatan`),
    list.map(([t, f]) => h('article', { class: 'finding minor' },
      h('div', {}, h('h3', {}, rowName(t, f)), h('p', { class: 'where' }, `${t.columns[f.column].title} · ${label(t)}`)),
      h('div', { class: 'why' }, h('p', { class: 'sum' }, `Tertulis ${f.written}, menurut hitungan ${f.expected}.`), h('p', {}, f.reason),
        h('div', { class: 'tools' }, jump(t, f))))));

  // ---------------------------------------------------------------- tabel

  const renderTables = () => {
    $('tables-section').hidden = !report.tables.length;
    const marks = [['var(--bad-bg)', 'Tidak cocok', total((t) => wrongs(t).length)], ['var(--warn-bg)', 'Cocok bila ada desimal tersembunyi', total((t) => t.findings.length - wrongs(t).length)],
      ['var(--user-bg)', 'Dibetulkan pengguna', total((t) => t.rows.reduce((s, r) => s + r.cells.filter((c) => c && c.source === 'USER').length, 0))]];
    $('legend').replaceChildren(...marks.filter((m) => m[2]).map(([color, text]) => h('li', {}, h('i', { style: { background: color } }), text)));
    const scroll = new Map([...document.querySelectorAll('.sheet')].map((e) => [e.id, [e.scrollLeft, e.scrollTop]]));
    $('tables').replaceChildren(...report.tables.map(block));
    for (const [id, [x, y]] of scroll) if ($(id)) $(id).scrollTo(x, y);
  };

  const block = (t) => {
    const wrong = wrongs(t).length;
    const badge = t.checked === 0 ? ['none', 'Tidak ada hitungan'] : wrong ? ['bad', `${num(wrong)} tidak cocok`] : ['good', 'Semua cocok'];
    return h('article', { class: 'table-block' },
      h('header', {}, h('h3', {}, t.title || `Tabel ${t.id}`), h('span', { class: `badge ${badge[0]}` }, badge[1]),
        h('span', { class: 'quiet' }, `${label(t)}, ${num(t.rows.length)} baris${job ? '. Klik sel untuk melihat gambar aslinya atau membetulkannya.' : ''}`)),
      sheet(t), t.notes.map((n) => h('p', { class: 'quiet more' }, n)));
  };

  const sheet = (t) => {
    const marks = new Map();
    for (const f of t.findings) {
      const css = f.kind === 'ROUNDING' ? 'near' : f.consequence ? 'carried' : 'wrong';
      const key = `${f.row}:${f.column}`;
      if (marks.get(key) !== 'wrong') marks.set(key, css);
    }
    const all = expanded.has(t.id) || t.rows.length <= FIRST_ROWS;
    const rows = all ? t.rows : t.rows.slice(0, FIRST_ROWS);
    const body = h('tbody', {}, rows.map((r, i) => h('tr', { class: `${r.kind}${r.level === 0 && r.kind === 'ITEM' && t.rows.some((x) => x.level > 0) ? ' top' : ''}` },
      r.cells.map((c, j) => c && cell(t, c, i, j, marks.get(`${i}:${j}`), r)))));
    const wrap = h('div', { class: 'sheet', id: `sheet-${t.id}` }, h('table', { onkeydown: (e) => move(e, t) },
      h('thead', {}, t.header.map((line) => h('tr', {}, line.map((x) => h('th', { colspan: x.colSpan > 1 && x.colSpan, rowspan: x.rowSpan > 1 && x.rowSpan, scope: 'col' }, x.text)))),
        h('tr', {}, t.columns.map((c, j) => h('th', { class: `role${c.pinned ? ' pinned' : ''}` },
          h('button', { type: 'button', title: 'Arti kolom menurut aplikasi', disabled: !job, onclick: () => column(t.id, j) }, c.roleText))))),
      body));
    return all ? wrap : h('div', {}, wrap, h('p', { class: 'more' }, h('button', { type: 'button', onclick: () => { expanded.add(t.id); renderTables(); } },
      `Tampilkan semua ${num(t.rows.length)} baris`)));
  };

  const cell = (t, c, i, j, css, r) => {
    const column = t.columns[j];
    const name = [css, c.number && column.numeric ? 'n' : 'text', column.role.measure === 'LABEL' && 'label', c.source === 'USER' && 'edited', c.blind && 'blind'];
    return h('td', {
      class: name.filter(Boolean).join(' '), colspan: c.span > 1 && c.span, 'data-r': i, 'data-c': j, tabindex: i === 0 && j === 0 ? '0' : '-1',
      style: column.role.measure === 'LABEL' && r.level > 0 && { 'padding-left': `${8 + 14 * Math.min(r.level, 5)}px` },
      onclick: () => select(t.id, i, j, false),
    }, c.text);
  };

  /** Panah memindahkan sel, Enter membuka rinciannya. */
  const move = (e, t) => {
    const at = e.target.closest('td');
    if (!at) return;
    const step = { ArrowUp: [-1, 0], ArrowDown: [1, 0], ArrowLeft: [0, -1], ArrowRight: [0, 1] }[e.key];
    if (e.key === 'Enter') select(t.id, +at.dataset.r, +at.dataset.c, false);
    if (!step) return;
    e.preventDefault();
    let r = +at.dataset.r;
    let c = +at.dataset.c;
    for (;;) {
      r += step[0];
      c += step[1];
      if (r < 0 || c < 0 || r >= t.rows.length || c >= t.columns.length) return;
      const next = find(t.id, r, c);
      if (next) {
        at.tabIndex = -1;
        next.tabIndex = 0;
        next.focus();
        return;
      }
    }
  };

  const find = (id, r, c) => $(`sheet-${id}`)?.querySelector(`td[data-r="${r}"][data-c="${c}"]`);

  // ---------------------------------------------------------------- rincian sel

  const select = (id, row, column, scroll) => {
    const t = report.tables.find((x) => x.id === id);
    if (row >= FIRST_ROWS && !expanded.has(id)) {
      expanded.add(id);
      renderTables();
    }
    selected = { id, row, column };
    detail(t, row, column);
    mark();
    if (scroll) find(id, row, column)?.scrollIntoView({ block: 'center', inline: 'center' });
  };

  const mark = () => {
    for (const e of document.querySelectorAll('.linked, .current')) e.classList.remove('linked', 'current');
    const t = report.tables.find((x) => x.id === selected.id);
    if (!t) return;
    for (const f of t.findings) {
      if (f.row === selected.row && f.column === selected.column) for (const c of f.cells) find(t.id, c.row, c.column)?.classList.add('linked');
    }
    find(t.id, selected.row, selected.column)?.classList.add('current');
  };

  const close = () => {
    const was = selected;
    selected = null;
    $('panel').hidden = true;
    document.body.classList.remove('with-panel');
    for (const e of document.querySelectorAll('.linked, .current')) e.classList.remove('linked', 'current');
    if (was && was.row != null) find(was.id, was.row, was.column)?.focus({ preventScroll: true });
  };

  const openPanel = (title, where, ...kids) => {
    $('panel').replaceChildren(h('div', { class: 'panel-head' }, h('div', {}, h('h2', { id: 'panel-title' }, title), h('p', { class: 'where' }, where)),
      h('button', { type: 'button', onclick: close, 'aria-label': 'Tutup rincian' }, 'Tutup')), ...kids.filter(Boolean));
    $('panel').hidden = false;
    document.body.classList.add('with-panel');
  };

  const SOURCE = {
    TEXT: 'Dari teks di dalam PDF, jadi pasti sama dengan yang tercetak.',
    USER: 'Dibetulkan pengguna.',
  };

  const detail = (t, row, index) => {
    const r = t.rows[row];
    const c = r.cells[index];
    if (!c) return;
    const col = t.columns[index];
    const source = SOURCE[c.source] || (c.readings > 1 ? `Dibaca Qwen ${num(c.readings)} kali dengan hasil sama.` : 'Dibaca Qwen satu kali.');
    const issues = t.findings.filter((f) => f.row === row && f.column === index);
    openPanel(r.name, col.title,
      job && view(r.page, c.box),
      ...issues.map((f) => h('div', { class: `issue${f.kind === 'ROUNDING' ? ' near' : ''}` },
        h('b', {}, f.expected ? `Tertulis ${f.written}, ${f.kind === 'LIMIT' ? 'batasnya' : 'seharusnya'} ${f.expected}` : `Tertulis ${f.written}`),
        f.formula && h('span', {}, f.formula), f.arithmetic && h('span', { class: 'sum' }, f.arithmetic), f.reason && h('span', {}, f.reason))),
      job ? editor(t, row, index, c) : h('p', {}, c.text || 'Sel kosong'),
      h('p', { class: 'quiet' }, source, c.other != null && ` Bacaan lain: “${c.other || 'kosong'}”.`,
        c.blind && ' Angka ini tidak ikut rumus mana pun, jadi cocokkan dengan gambarnya.'),
      job && roleChooser(t, index));
  };

  /** Potongan halaman di sekitar sel, dengan selnya ditandai. */
  const view = (number, box) => {
    const page = report.pages.find((p) => p.number === number);
    const w = Math.max(box[2] - box[0], 60);
    const hgt = Math.max(box[3] - box[1], 24);
    const x0 = Math.max(0, box[0] - Math.max(w * 0.8, 120));
    const x1 = Math.min(page.width, box[2] + Math.max(w * 0.8, 120));
    const y0 = Math.max(0, box[1] - hgt * 1.6);
    const y1 = Math.min(page.height, box[3] + hgt * 1.6);
    const area = [x0, y0, x1, y1].map(Math.round);
    const pct = (v, from, to) => `${(100 * (v - from)) / (to - from)}%`;
    return h('div', { class: 'view', style: { 'aspect-ratio': `${area[2] - area[0]} / ${area[3] - area[1]}` } },
      h('img', { src: picture(number, area), alt: 'Potongan dokumen asli di sekitar sel ini' }),
      h('i', { style: { left: pct(box[0], x0, x1), top: pct(box[1], y0, y1), width: pct(box[2] - box[0] + x0, x0, x1), height: pct(box[3] - box[1] + y0, y0, y1) } }));
  };

  const editor = (t, row, index, c) => {
    const input = h('input', { type: 'text', value: c.text, autocomplete: 'off', spellcheck: 'false' });
    const save = guard(async (e) => {
      e.preventDefault();
      accept(await call('/api/sel', { id: job, tabel: t.id, baris: row, kolom: index }, { method: 'POST', body: input.value }));
      detail(report.tables.find((x) => x.id === t.id), row, index);
      mark();
    });
    return h('form', { onsubmit: save }, h('label', {}, 'Isi sel', input),
      h('div', {}, h('button', { type: 'submit', class: 'main' }, 'Simpan dan hitung ulang')));
  };

  // ---------------------------------------------------------------- arti kolom

  const ROLES = [
    ['NUMBER|NONE|NONE', 'Nomor'], ['LABEL|NONE|NONE', 'Uraian pekerjaan'], ['UNIT|NONE|NONE', 'Satuan'],
    ['VOLUME|NONE|NONE', 'Volume kontrak'], ['VOLUME|PREVIOUS|NONE', 'Volume s.d. periode lalu'], ['VOLUME|CURRENT|NONE', 'Volume periode ini'],
    ['VOLUME|CUMULATIVE|NONE', 'Volume s.d. periode ini'], ['VOLUME|REMAINING|NONE', 'Sisa volume'],
    ['PRICE|NONE|NONE', 'Harga satuan'], ['AMOUNT|NONE|NONE', 'Jumlah harga'], ['AMOUNT|PREVIOUS|NONE', 'Nilai s.d. periode lalu'],
    ['AMOUNT|CURRENT|NONE', 'Nilai periode ini'], ['AMOUNT|CUMULATIVE|NONE', 'Nilai s.d. periode ini'],
    ['WEIGHT|NONE|CONTRACT', 'Bobot terhadap kontrak'], ['WEIGHT|NONE|SECTION', 'Bobot terhadap bagiannya'],
    ['PROGRESS|PREVIOUS|CONTRACT', 'Progres s.d. periode lalu, terhadap kontrak'], ['PROGRESS|CURRENT|CONTRACT', 'Progres periode ini, terhadap kontrak'],
    ['PROGRESS|CUMULATIVE|CONTRACT', 'Progres s.d. periode ini, terhadap kontrak'],
    ['PROGRESS|PREVIOUS|ITEM', 'Progres s.d. periode lalu, terhadap itemnya'], ['PROGRESS|CURRENT|ITEM', 'Progres periode ini, terhadap itemnya'],
    ['PROGRESS|CUMULATIVE|ITEM', 'Progres s.d. periode ini, terhadap itemnya'],
    ['PROGRESS|PREVIOUS|SECTION', 'Progres s.d. periode lalu, terhadap bagiannya'], ['PROGRESS|CURRENT|SECTION', 'Progres periode ini, terhadap bagiannya'],
    ['PROGRESS|CUMULATIVE|SECTION', 'Progres s.d. periode ini, terhadap bagiannya'],
    ['PROGRESS|PLAN|CONTRACT', 'Rencana progres'], ['PROGRESS|DEVIATION|CONTRACT', 'Deviasi'], ['NOTE|NONE|NONE', 'Keterangan'], ['OTHER|NONE|NONE', 'Abaikan kolom ini'],
  ];

  const roleChooser = (t, index) => {
    const c = t.columns[index];
    const now = [c.role.measure, c.role.period, c.role.basis].join('|');
    const change = guard(async (e) => {
      const [ukuran, periode, dasar] = e.target.value.split('|');
      accept(await call('/api/kolom', { id: job, tabel: t.id, kolom: index, ...(ukuran && { ukuran, periode, dasar, versi: c.role.variant, bagian: c.role.part }) }, { method: 'POST' }));
      const fresh = report.tables.find((x) => x.id === t.id);
      if (selected && selected.row != null) detail(fresh, selected.row, index);
      else column(t.id, index);
    });
    return h('label', {}, 'Arti kolom ini', h('select', { onchange: change },
      h('option', { value: '', selected: !c.pinned }, `Otomatis: ${c.pinned ? 'tebak ulang' : c.roleText}`),
      ROLES.map(([value, text]) => h('option', { value, selected: c.pinned && value === now }, text))));
  };

  const column = (id, index) => {
    const t = report.tables.find((x) => x.id === id);
    selected = { id, row: null, column: index };
    const rules = t.rules.filter((r) => r.column === t.columns[index].title);
    openPanel(t.columns[index].title, 'Arti kolom menentukan rumus apa yang diperiksa. Betulkan bila tebakannya keliru.', roleChooser(t, index),
      rules.length ? h('div', {}, h('h3', {}, 'Rumus di kolom ini'), h('ul', { class: 'quiet' }, rules.map((r) => h('li', {}, `${r.formula}: ${num(r.matched)} dari ${num(r.checked)} cocok`))))
        : h('p', { class: 'quiet' }, 'Tidak ada rumus yang diperiksa di kolom ini.'));
    mark();
  };

  // ---------------------------------------------------------------- rumus dan halaman

  const renderRules = () => {
    const tables = report.tables.filter((t) => t.rules.length);
    $('rules-section').hidden = !tables.length;
    $('rules').replaceChildren(...tables.map((t) => h('details', { class: 'rules' },
      h('summary', {}, `${t.title || `Tabel ${t.id}`}, ${label(t)}: ${num(t.matched)} dari ${num(t.checked)} cocok`),
      h('div', { class: 'table-wrap' }, h('table', { class: 'plain' },
        h('thead', {}, h('tr', {}, h('th', { scope: 'col' }, 'Kolom'), h('th', { scope: 'col' }, 'Rumus'), h('th', { scope: 'col', class: 'num' }, 'Cocok'))),
        h('tbody', {}, t.rules.map((r) => h('tr', {}, h('td', {}, r.column), h('td', {}, r.formula),
          h('td', { class: 'num' }, r.matched === r.checked ? num(r.checked) : h('b', {}, `${num(r.matched)} dari ${num(r.checked)}`))))))))));
  };

  const renderPages = () => {
    $('pages-section').hidden = !job || !report.pages.length;
    if (!job) return;
    const old = new Map([...document.querySelectorAll('#pages li')].map((e) => [e.dataset.key, e]));
    $('pages').replaceChildren(...report.pages.map((p) => {
      const state = { WAITING: 'menunggu', READING: 'sedang dibaca', FAILED: 'gagal dibaca' }[p.state];
      const text = [p.scanned ? 'pindaian' : 'digital', p.tables ? `${num(p.tables)} tabel` : null, state].filter(Boolean).join(', ');
      const key = `${p.number}|${text}|${p.note}`;
      return old.get(key) || h('li', { 'data-key': key }, h('a', { href: `/api/gambar?id=${job}&halaman=${p.number}`, target: '_blank', rel: 'noopener' },
        h('img', { src: `/api/gambar?id=${job}&halaman=${p.number}`, alt: '', loading: 'lazy' }), h('b', {}, `Halaman ${p.number}`), h('span', { class: 'quiet' }, p.note || text)));
    }));
  };

  // ---------------------------------------------------------------- mulai

  const sample = (name, title) => guard(async () => {
    const r = await fetch(`/contoh/${name}.pdf`);
    if (!r.ok) throw new Error('Contoh tidak bisa dibuka.');
    $('range').value = '';
    await open(new File([await r.blob()], title, { type: 'application/pdf' }));
  });

  const start = () => {
    job = null;
    report = null;
    close();
    $('start').hidden = false;
    for (const id of ['bar', 'result', 'work', 'message']) $(id).hidden = true;
    document.title = 'Cek BA: periksa hitungan lampiran progres';
    $('file').value = '';
    $('engine').dataset.key = '';
    renderEngine();
  };

  $('file').addEventListener('change', (e) => { if (e.target.files[0]) open(e.target.files[0]); });
  $('sample-digital').addEventListener('click', sample('digital', 'Contoh lampiran digital.pdf'));
  $('sample-scan').addEventListener('click', sample('pindaian', 'Contoh berita acara pindaian.pdf'));
  $('again').addEventListener('click', start);
  $('excel').addEventListener('click', () => download('/api/excel'));
  $('html').addEventListener('click', () => download('/api/laporan'));
  $('print').addEventListener('click', () => print());
  $('halt').addEventListener('click', guard(async () => {
    $('halt').disabled = true;
    try {
      await call('/api/berhenti', { id: job }, { method: 'POST' });
    } finally {
      $('halt').disabled = false;
    }
  }));
  document.addEventListener('keydown', (e) => { if (e.key === 'Escape' && selected) close(); });
  for (const type of ['dragover', 'dragleave', 'drop']) {
    document.addEventListener(type, (e) => {
      e.preventDefault();
      if ($('start').hidden) return;
      $('drop').classList.toggle('over', type === 'dragover');
      if (type === 'drop' && e.dataTransfer.files[0]) open(e.dataTransfer.files[0]);
    });
  }

  const embedded = JSON.parse($('data').textContent);
  if (embedded) {
    report = embedded;
    show('DONE');
  } else {
    start();
    checkEngine();
  }
}
