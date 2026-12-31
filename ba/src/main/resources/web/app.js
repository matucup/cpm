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
  const para = (text, css) => (text ? h('p', { class: css }, text) : null);
  const link = (text, action) => h('button', { type: 'button', class: 'link', onclick: action }, text);

  /** Tabel sederhana; kolom yang judulnya diawali "#" berisi angka dan rata kanan. */
  const plain = (heads, rows, css) => {
    const names = heads.map((x) => x.replace(/^#/, ''));
    const align = heads.map((x) => x.startsWith('#') && 'num');
    return h('div', { class: 'table-wrap' }, h('table', { class: `plain ${css || ''}` },
      h('thead', {}, h('tr', {}, names.map((x, i) => h('th', { scope: 'col', class: align[i] }, x)))),
      h('tbody', {}, rows.map((r) => h('tr', {}, r.map((x, i) => h('td', { class: align[i] }, x)))))));
  };

  /** Mengganti seluruh isi elemen; bagian yang kosong dilewati. */
  const fill = (box, ...kids) => box.replaceChildren(...kids.flat(2).filter((x) => x != null && x !== false && x !== ''));
  const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'Mei', 'Jun', 'Jul', 'Agu', 'Sep', 'Okt', 'Nov', 'Des'];
  /** Dari "2026-06-30T14:05:00" menjadi "30 Jun 2026 pukul 14.05". */
  const moment = (iso) => {
    const [y, m, d] = iso.slice(0, 10).split('-');
    return `${+d} ${MONTHS[m - 1]} ${y} pukul ${iso.slice(11, 16).replace(':', '.')}`;
  };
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
    if (file.size > MAX_BYTES) {
      throw new Error(`${file.name} berukuran ${num(file.size / 1048576)} MB; batasnya ${MAX_BYTES / 1048576} MB.`);
    }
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
    $('work-now').textContent = view.state === 'QUEUED' ? 'Menunggu dokumen sebelumnya selesai dibaca.'
        : view.steps.at(-1) || 'Membuka dokumen.';
    const known = view.total > 0;
    const part = known ? view.done / view.total : 0;
    $('meter').classList.toggle('unknown', !known);
    $('meter').setAttribute('aria-valuenow', Math.round(100 * part));
    $('meter-fill').style.width = known ? `${100 * part}%` : '';
    const left = part > 0.03 && view.seconds > 8 ? (view.seconds / part) * (1 - part) : 0;
    $('work-eta').textContent = known
      ? `${num(view.done)} dari ${num(view.total)} sel terbaca${left > 0 ? `,
      sisa sekitar ${duration(left)}` : ''}. Hasil per halaman muncul di bawah begitu selesai.` : '';
    $('steps').replaceChildren(...view.steps.map((s) => h('li', {}, s)));
  };

  // ---------------------------------------------------------------- Qwen

  const SIZES = {
    'qwen3.5:2b': ['2,7 GB', 'Paling cepat dan paling banyak diuji'],
    'qwen3.5:4b': ['3,3 GB', 'Hampir 3 kali lebih lama; hasil ujinya sama dengan 2b'],
    'qwen3.5:9b': ['6,6 GB', 'Untuk kartu grafis 8 GB ke atas; belum diuji di aplikasi ini'],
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
    const key = JSON.stringify([engine.running, engine.models.map((m) => m.name), engine.chosen,
        d && [d.model, d.active, d.error]]);
    if (d && d.active && box.dataset.key === key) {
      moveDownload(d);
      return;
    }
    if (box.dataset.key === key) return;
    box.dataset.key = key;
    const head = (css, text, ...more) => h('div', { class: 'engine-head' }, h('p', {}, h('span', { class: `dot ${css}` }), text),
        ...more);
    if (!engine.running) {
      box.replaceChildren(head('off', 'Qwen belum siap'),
        h('p', { class: 'quiet' }, 'PDF digital tetap bisa diperiksa sekarang. Untuk membaca hasil pindai dan foto:'),
        h('ol', { class: 'quiet' }, h('li', {}, 'Pasang Ollama dari ',
            h('a', { href: 'https://ollama.com/download', target: '_blank', rel: 'noreferrer' }, 'ollama.com/download'),
            ' (sekitar 2 GB), lalu jalankan. Tidak perlu membuat akun.'),
          h('li', {}, 'Kembali ke halaman ini. Pilihan model Qwen akan muncul sendiri.')));
      return;
    }
    if (d && d.active) {
      box.replaceChildren(head('off', `Mengunduh ${d.model}`),
          h('div', { class: 'meter', id: 'pull-meter' }, h('i', { id: 'pull-fill' })),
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
    const select = h('select', { id: 'model' },
        engine.models.map((m) => h('option', { value: m.name, selected: m.name === engine.chosen },
      `${m.name} (${size(m.bytes)})`)));
    fill(box, head('on', 'Qwen siap membaca hasil pindai', h('label', {}, 'Model ', select)),
      !engine.local && h('p', { class: 'warnline' },
      `Ollama berjalan di komputer lain (${engine.address}). Gambar halaman akan dikirim ke sana.`),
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
    $('file-source').textContent = `${num(report.pages.length)} halaman${scans ? `,
        ${num(scans)} pindaian` : ''}${report.model && scans ? `, dibaca ${report.model}` : ''}`;
    headline(state);
    figures();
    $('claims').replaceChildren(...report.claims
        .map((c) => h('li', { class: !c.match && 'bad' }, h('b', { 'aria-hidden': 'true' }, c.match ? '✓' : '✕'),
        h('span', {}, c.note), h('q', {}, c.text))));
    $('claims').hidden = report.claims.length === 0;
    $('notes').replaceChildren(...report.notes.map((x) => h('li', {}, x)));
    $('notes').hidden = report.notes.length === 0;
    renderFindings();
    renderTables();
    renderRules();
    renderPages();
    $('foot').textContent = `Diperiksa ${moment(report.generatedAt)} oleh Cek BA ${report.version}. `
      + 'Angka dihitung ulang dengan rumus biasa, bukan oleh AI. Dugaan penyebab hanya petunjuk; keputusan tetap pada pemeriksa.';
    if (selected) mark();
  };

  const verdict = (running) => {
    const checked = total((t) => t.checked);
    const wrong = total((t) => wrongs(t).length);
    if (!report.tables.length) {
      return running ? ['Mencari tabel progres', 'Hasil muncul di sini begitu satu tabel selesai dibaca.']
        : ['Tidak ada tabel angka yang terbaca', 'Aplikasi mengenali tabel dari garis-garisnya. Pastikan halaman lampirannya '
          + 'ikut diunggah dan garis tabelnya terlihat.'];
    }
    if (checked === 0) {
      return ['Tabelnya terbaca, tetapi tidak ada hitungan untuk diperiksa', 'Tabel ini hanya memuat angka yang berdiri sendiri, '
        + 'misalnya volume terpasang tanpa volume kontrak atau total. Isinya tetap bisa diunduh ke Excel.'];
    }
    if (wrong === 0) {
      return ['Semua hitungan cocok',
        `${num(checked)} hubungan hitung sudah diuji, dengan memperhitungkan pembulatan angka yang tercetak.`];
    }
    // Angka pindaian yang bacaannya belum meyakinkan belum tentu salah di dokumennya.
    const doubt = total((t) => wrongs(t).filter((f) => f.trust === 'UNSURE').length);
    const parts = [];
    if (wrong > doubt) parts.push(`${num(wrong - doubt)} angka perlu diperbaiki`);
    if (doubt > 0) parts.push(`${num(doubt)}${wrong > doubt ? '' : ' angka'} perlu dicek`);
    const failed = total((t) => t.checked - t.matched);
    return [parts.join(', '), `${num(checked)} hubungan hitung diuji dan ${num(failed)} di antaranya tidak cocok. `
      + 'Satu angka yang salah bisa merusak beberapa hubungan sekaligus.'];
  };

  const headline = (state) => {
    const running = state === 'QUEUED' || state === 'RUNNING';
    const [title, text] = verdict(running);
    const partial = running && report.tables.length > 0;
    $('title').textContent = partial ? `Sementara: ${title.charAt(0).toLowerCase()}${title.slice(1)}` : title;
    $('headline').textContent = state === 'STOPPED'
      ? `${text} Pembacaan dihentikan, jadi halaman yang belum terbaca tidak ikut dinilai.` : text;
  };

  const figures = () => {
    const tile = (label, value, note) => h('div', {}, h('dt', {}, label), h('dd', {}, value), para(note));
    const checked = total((t) => t.checked);
    const blind = total((t) => t.blind);
    fill($('figures'),
      tile('Tabel', num(report.tables.length)),
      checked > 0 && tile('Hubungan hitung cocok', `${num(total((t) => t.matched))} dari ${num(checked)}`),
      blind > 0 && tile('Angka pindaian tanpa pembanding', num(blind), 'Tidak ikut rumus mana pun, jadi hanya bisa dibaca dua '
        + 'kali, bukan dihitung ulang. Cocokkan dengan mata; angkanya digarisbawahi titik-titik.'));
  };

  const TRUST = {
    CERTAIN: '',
    REREAD: 'Dibaca Qwen dua kali dengan hasil sama.',
    UNSURE: 'Baru sekali terbaca Qwen, atau hasil bacanya berbeda-beda. Cocokkan dulu dengan gambarnya.',
  };

  const label = (t) => {
    const pages = t.pages.length > 1 ? `halaman ${t.pages[0]}–${t.pages.at(-1)}` : `halaman ${t.pages[0]}`;
    return report.tables.length > 1 ? `Tabel ${t.id}, ${pages}` : pages;
  };
  const rowName = (t, f) => (f.row < 0 ? 'Seluruh kolom' : t.rows[f.row].name);
  const place = (t, f) => `${t.columns[f.column].title} · ${label(t)}`;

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
    const clean = !parts.length && !small.length;
    fill($('findings'), parts, clean && para('Tidak ada selisih di luar pembulatan.', 'allgood'),
      small.length > 0 && minor(small));
  };

  const strip = (t, f) => {
    if (f.row < 0) return null;
    const src = job ? rowImage(t, f) : report.evidence[`${t.id}:${f.row}:${f.column}`];
    return src ? h('img', { class: 'strip', src, alt: `Potongan dokumen: ${rowName(t, f)}`, loading: 'lazy' }) : null;
  };

  const picture = (page, [x0, y0, x1, y1]) =>
    `/api/gambar?${new URLSearchParams({ id: job, halaman: page, x0, y0, x1, y1 })}`;

  /** Hanya bagian baris yang ikut dihitung; seluruh baris terlalu lebar untuk terbaca. */
  const rowImage = (t, f) => {
    const r = t.rows[f.row];
    const own = f.cells.filter((c) => c.row === f.row).map((c) => c.column).concat(f.column);
    const from = Math.max(0, Math.min(...own) - 1);
    const boxes = r.cells.slice(from, Math.max(...own) + 2).filter(Boolean).map((c) => c.box);
    return picture(r.page, [Math.min(...boxes.map((b) => b[0])) - 4, Math.min(...boxes.map((b) => b[1])) - 5,
      Math.max(...boxes.map((b) => b[2])) + 4, Math.max(...boxes.map((b) => b[3])) + 5]);
  };

  const KIND = { LIMIT: 'Melewati batas: ', BROKEN: 'Galat Excel: ' };

  const values = (f) => {
    const value = (name, text, css) => text && h('div', { class: css }, h('span', {}, name), h('b', {}, text));
    return h('div', { class: 'values' }, value('Tertulis', f.written, 'is'),
      value(f.kind === 'LIMIT' ? 'Batas' : 'Seharusnya', f.expected), value('Selisih', f.difference));
  };

  const jump = (t, f, text) => (f.row < 0 ? text : link(text, () => select(t.id, f.row, f.column, true)));

  const single = (t, f) => h('article', { class: 'finding' },
    h('div', {}, h('h3', {}, rowName(t, f)), para(`${KIND[f.kind] || ''}${place(t, f)}`, 'where'), values(f)),
    h('div', { class: 'why' }, strip(t, f), para(f.arithmetic, 'sum'),
      para(f.reason || (f.kind === 'LIMIT' ? `${f.formula}.` : '')), para(f.impact),
      para(TRUST[f.trust], f.trust === 'UNSURE' ? 'warnline' : 'quiet'),
      h('div', { class: 'tools' }, f.row >= 0 && jump(t, f, 'Lihat di tabel'),
        f.evidence > 1 && h('span', {}, `Ditunjuk oleh ${num(f.evidence)} hubungan hitung`))));

  /** Kesalahan yang sama di banyak baris cukup dijelaskan sekali. */
  const grouped = (t, list) => h('article', { class: 'finding whole' },
    h('div', {}, h('h3', {}, `${num(list.length)} baris memakai rumus yang salah`), para(place(t, list[0]), 'where')),
    para(list[0].reason),
    plain(['Baris', '#Tertulis', '#Seharusnya', '#Selisih', 'Perhitungan'],
      list.map((f) => [jump(t, f, rowName(t, f)), f.written, h('b', {}, f.expected), f.difference, f.arithmetic])));

  const minor = (list) => h('details', { class: 'rules' },
    h('summary', {}, `${num(list.length)} selisih turunan atau pembulatan`),
    plain(['Baris', 'Kolom', '#Tertulis', '#Menurut hitungan', 'Keterangan'],
      list.map(([t, f]) => [jump(t, f, rowName(t, f)), place(t, f), f.written, f.expected, f.reason])));

  // ---------------------------------------------------------------- tabel

  const renderTables = () => {
    $('tables-section').hidden = !report.tables.length;
    const edited = (r) => r.cells.filter((c) => c && c.source === 'USER').length;
    const marks = [
      ['var(--bad-bg)', 'Tidak cocok', total((t) => wrongs(t).length)],
      ['var(--warn-bg)', 'Cocok bila ada desimal tersembunyi', total((t) => t.findings.length - wrongs(t).length)],
      ['var(--user-bg)', 'Dibetulkan pengguna', total((t) => t.rows.reduce((s, r) => s + edited(r), 0))],
    ].filter((m) => m[2]);
    fill($('legend'), marks.map(([color, text]) => h('li', {}, h('i', { style: { background: color } }), text)));
    const scroll = [...document.querySelectorAll('.sheet')].map((e) => [e.id, e.scrollLeft, e.scrollTop]);
    fill($('tables'), report.tables.map(block));
    for (const [id, x, y] of scroll) $(id)?.scrollTo(x, y);
  };

  const block = (t) => {
    const wrong = wrongs(t).length;
    const [css, text] = t.checked === 0 ? ['none', 'Tidak ada hitungan']
      : wrong ? ['bad', `${num(wrong)} tidak cocok`] : ['good', 'Semua cocok'];
    const hint = job ? '. Klik sel untuk melihat gambar aslinya atau membetulkannya.' : '';
    return h('article', { class: 'table-block' },
      h('header', {}, h('h3', {}, t.title || `Tabel ${t.id}`), h('span', { class: `badge ${css}` }, text),
        h('span', { class: 'quiet' }, `${label(t)}, ${num(t.rows.length)} baris${hint}`)),
      sheet(t), t.notes.map((n) => para(n, 'quiet more')));
  };

  /** Nomor kolom pertama setiap judul, dengan memperhitungkan judul di atasnya yang menjulur ke bawah. */
  const places = (header) => {
    const taken = header.map(() => new Set());
    return header.map((line, r) => {
      let c = 0;
      return line.map((x) => {
        while (taken[r].has(c)) c++;
        const at = c;
        for (let i = r; i < Math.min(header.length, r + x.rowSpan); i++) {
          for (let k = 0; k < x.colSpan; k++) taken[i].add(at + k);
        }
        c += x.colSpan;
        return at;
      });
    });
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
    const nested = t.rows.some((r) => r.level > 0);
    // Kolom uraian tetap terlihat saat tabel yang lebar digeser ke samping.
    const label = t.columns.findLastIndex((c) => c.role.measure === 'LABEL');
    const at = places(t.header);
    const heading = (x, r, i) => h('th', {
      class: at[r][i] === label && x.colSpan === 1 && 'pin', scope: 'col',
      colspan: x.colSpan > 1 && x.colSpan, rowspan: x.rowSpan > 1 && x.rowSpan,
    }, x.text);
    const role = (c, j) => h('th', { class: `role${c.pinned ? ' pinned' : ''}${j === label ? ' pin' : ''}` },
      h('button', { type: 'button', title: `Arti kolom: ${c.roleText}`, disabled: !job, onclick: () => column(t.id, j) },
        c.roleBrief));
    const css = (i, j) => `${marks.get(`${i}:${j}`) || ''}${j === label ? ' pin' : ''}`;
    const row = (r, i) => h('tr', { class: `${r.kind}${nested && r.level === 0 && r.kind === 'ITEM' ? ' top' : ''}` },
      r.cells.map((c, j) => c && cell(t, c, i, j, css(i, j), r)));
    const wrap = h('div', { class: 'sheet', id: `sheet-${t.id}` }, h('table', { onkeydown: (e) => move(e, t) },
      h('thead', {}, t.header.map((line, r) => h('tr', {}, line.map((x, i) => heading(x, r, i)))),
        h('tr', {}, t.columns.map(role))),
      h('tbody', {}, rows.map(row))));
    if (all) return wrap;
    const more = () => {
      expanded.add(t.id);
      renderTables();
    };
    return h('div', {}, wrap, h('p', { class: 'more' },
      h('button', { type: 'button', onclick: more }, `Tampilkan semua ${num(t.rows.length)} baris`)));
  };

  const cell = (t, c, i, j, css, r) => {
    const column = t.columns[j];
    const name = [css, c.number && column.numeric && column.role.measure !== 'NUMBER' ? 'n' : 'text',
        column.role.measure === 'LABEL' && 'label', c.source === 'USER' && 'edited', c.blind && 'blind'];
    return h('td', {
      class: name.filter(Boolean).join(' '), colspan: c.span > 1 && c.span, 'data-r': i, 'data-c': j, tabindex: i === 0 && j === 0
          ? '0' : '-1',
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
    // Panel mempersempit tabel, jadi sel yang dipilih bisa tergeser keluar layar.
    const where = scroll ? 'center' : 'nearest';
    find(id, row, column)?.scrollIntoView({ block: where, inline: where });
  };

  const mark = () => {
    for (const e of document.querySelectorAll('.linked, .current')) e.classList.remove('linked', 'current');
    const t = report.tables.find((x) => x.id === selected.id);
    if (!t) return;
    for (const f of t.findings) {
      if (f.row !== selected.row || f.column !== selected.column) continue;
      for (const c of f.cells) find(t.id, c.row, c.column)?.classList.add('linked');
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
    fill($('panel'),
      h('div', { class: 'panel-head' },
        h('div', {}, h('h2', { id: 'panel-title' }, title), para(where, 'where')),
        h('button', { type: 'button', onclick: close, 'aria-label': 'Tutup rincian' }, 'Tutup')),
      kids);
    $('panel').hidden = false;
    document.body.classList.add('with-panel');
  };

  const SOURCE = {
    TEXT: 'Dari teks di dalam PDF, jadi pasti sama dengan yang tercetak.',
    USER: 'Dibetulkan pengguna.',
  };

  /** Dari mana isi sel berasal dan seberapa bisa dipercaya. */
  const origin = (c) => {
    const parts = [];
    if (c.text) {
      const read = c.readings > 1 ? `Dibaca Qwen ${num(c.readings)} kali dengan hasil sama.` : 'Dibaca Qwen satu kali.';
      parts.push(SOURCE[c.source] || read);
    }
    if (c.other != null) parts.push(`Bacaan lain: “${c.other || 'kosong'}”.`);
    if (c.blind) parts.push('Angka ini tidak ikut rumus mana pun, jadi cocokkan dengan gambarnya.');
    return parts.join(' ');
  };

  const issue = (f) => {
    const should = f.expected && `, ${f.kind === 'LIMIT' ? 'batasnya' : 'seharusnya'} ${f.expected}`;
    return h('div', { class: `issue${f.kind === 'ROUNDING' ? ' near' : ''}` }, h('b', {}, `Tertulis ${f.written}${should}`),
      para(f.formula), para(f.arithmetic, 'sum'), para(f.reason));
  };

  const detail = (t, row, index) => {
    const r = t.rows[row];
    const c = r.cells[index];
    if (!c) return;
    openPanel(r.name, t.columns[index].title,
      job && view(r.page, c.box),
      t.findings.filter((f) => f.row === row && f.column === index).map(issue),
      job ? editor(t, row, index, c) : para(c.text || 'Sel kosong'),
      para(origin(c), 'quiet'),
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
      h('i', { style: {
        left: pct(box[0], x0, x1), width: pct(box[2] - box[0] + x0, x0, x1),
        top: pct(box[1], y0, y1), height: pct(box[3] - box[1] + y0, y0, y1),
      } }));
  };

  const editor = (t, row, index, c) => {
    const input = h('input', { type: 'text', value: c.text, autocomplete: 'off', spellcheck: 'false' });
    const save = guard(async (e) => {
      e.preventDefault();
      const where = { id: job, tabel: t.id, baris: row, kolom: index };
      accept(await call('/api/sel', where, { method: 'POST', body: input.value }));
      detail(report.tables.find((x) => x.id === t.id), row, index);
      mark();
    });
    return h('form', { onsubmit: save }, h('label', {}, 'Isi sel', input),
      h('div', {}, h('button', { type: 'submit', class: 'main' }, 'Simpan dan hitung ulang')));
  };

  // ---------------------------------------------------------------- arti kolom

  const ROLES = [
    ['NUMBER|NONE|NONE', 'Nomor'], ['LABEL|NONE|NONE', 'Uraian pekerjaan'], ['UNIT|NONE|NONE', 'Satuan'],
    ['VOLUME|NONE|NONE', 'Volume kontrak'], ['VOLUME|PREVIOUS|NONE', 'Volume s.d. periode lalu'],
    ['VOLUME|CURRENT|NONE', 'Volume periode ini'],
    ['VOLUME|CUMULATIVE|NONE', 'Volume s.d. periode ini'], ['VOLUME|REMAINING|NONE', 'Sisa volume'],
    ['PRICE|NONE|NONE', 'Harga satuan'], ['AMOUNT|NONE|NONE', 'Jumlah harga'],
    ['AMOUNT|PREVIOUS|NONE', 'Nilai s.d. periode lalu'],
    ['AMOUNT|CURRENT|NONE', 'Nilai periode ini'], ['AMOUNT|CUMULATIVE|NONE', 'Nilai s.d. periode ini'],
    ['WEIGHT|NONE|CONTRACT', 'Bobot terhadap kontrak'], ['WEIGHT|NONE|SECTION', 'Bobot terhadap bagiannya'],
    ['PROGRESS|PREVIOUS|CONTRACT', 'Progres s.d. periode lalu, terhadap kontrak'],
    ['PROGRESS|CURRENT|CONTRACT', 'Progres periode ini, terhadap kontrak'],
    ['PROGRESS|CUMULATIVE|CONTRACT', 'Progres s.d. periode ini, terhadap kontrak'],
    ['PROGRESS|PREVIOUS|ITEM', 'Progres s.d. periode lalu, terhadap itemnya'],
    ['PROGRESS|CURRENT|ITEM', 'Progres periode ini, terhadap itemnya'],
    ['PROGRESS|CUMULATIVE|ITEM', 'Progres s.d. periode ini, terhadap itemnya'],
    ['PROGRESS|PREVIOUS|SECTION', 'Progres s.d. periode lalu, terhadap bagiannya'],
    ['PROGRESS|CURRENT|SECTION', 'Progres periode ini, terhadap bagiannya'],
    ['PROGRESS|CUMULATIVE|SECTION', 'Progres s.d. periode ini, terhadap bagiannya'],
    ['PROGRESS|PLAN|CONTRACT', 'Rencana progres'], ['PROGRESS|DEVIATION|CONTRACT', 'Deviasi'], ['NOTE|NONE|NONE', 'Keterangan'],
    ['OTHER|NONE|NONE', 'Abaikan kolom ini'],
  ];

  const roleChooser = (t, index) => {
    const c = t.columns[index];
    const now = [c.role.measure, c.role.period, c.role.basis].join('|');
    const change = guard(async (e) => {
      const [ukuran, periode, dasar] = e.target.value.split('|');
      const role = ukuran && { ukuran, periode, dasar, versi: c.role.variant, bagian: c.role.part };
      accept(await call('/api/kolom', { id: job, tabel: t.id, kolom: index, ...role }, { method: 'POST' }));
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
    const rules = t.rules.filter((r) => r.column === t.columns[index].title)
      .map((r) => h('li', {}, `${r.formula}: ${num(r.matched)} dari ${num(r.checked)} cocok`));
    openPanel(t.columns[index].title, 'Arti kolom menentukan rumus apa yang diperiksa. Betulkan bila tebakannya keliru.',
      roleChooser(t, index),
      rules.length ? h('div', {}, h('h3', {}, 'Rumus di kolom ini'), h('ul', { class: 'quiet' }, rules))
        : para('Tidak ada rumus yang diperiksa di kolom ini.', 'quiet'));
    mark();
  };

  // ---------------------------------------------------------------- rumus dan halaman

  const renderRules = () => {
    const tables = report.tables.filter((t) => t.rules.length);
    $('rules-section').hidden = !tables.length;
    const score = (r) => (r.matched === r.checked ? num(r.checked) : h('b', {}, `${num(r.matched)} dari ${num(r.checked)}`));
    const title = (t) => `${t.title || `Tabel ${t.id}`}, ${label(t)}: ${num(t.matched)} dari ${num(t.checked)} cocok`;
    fill($('rules'), tables.map((t) => h('details', { class: 'rules' }, h('summary', {}, title(t)),
      plain(['Kolom', 'Rumus', '#Cocok'], t.rules.map((r) => [r.column, r.formula, score(r)])))));
  };

  const PAGE = { WAITING: 'menunggu', READING: 'sedang dibaca', FAILED: 'gagal dibaca' };

  const renderPages = () => {
    $('pages-section').hidden = !job || !report.pages.length;
    if (!job) return;
    // Gambar halaman yang sudah tampil tidak dimuat ulang setiap kali hasilnya bertambah.
    const old = new Map([...document.querySelectorAll('#pages li')].map((e) => [e.dataset.key, e]));
    fill($('pages'), report.pages.map((p) => {
      const facts = [p.scanned ? 'pindaian' : 'digital', p.tables && `${num(p.tables)} tabel`, PAGE[p.state]];
      const text = p.note || facts.filter(Boolean).join(', ');
      const key = `${job}|${p.number}|${text}`;
      const src = `/api/gambar?id=${job}&halaman=${p.number}`;
      return old.get(key) || h('li', { 'data-key': key }, h('a', { href: src, target: '_blank', rel: 'noopener' },
        h('img', { src, alt: '', loading: 'lazy' }), h('b', {}, `Halaman ${p.number}`), h('span', { class: 'quiet' }, text)));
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
