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
    e.append(...kids.flat().filter((x) => x != null && x !== false));
    return e;
  };
  const MONTHS = ['Jan', 'Feb', 'Mar', 'Apr', 'Mei', 'Jun', 'Jul', 'Agu', 'Sep', 'Okt', 'Nov', 'Des'];
  const DAY = 86400000;
  const time = (iso) => Date.parse(iso + 'T00:00:00Z');
  const date = (iso) => {
    if (!iso) return '–';
    const d = new Date(time(iso));
    return `${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${d.getUTCFullYear()}`;
  };
  const number = new Intl.NumberFormat('id-ID', { maximumFractionDigits: 1 });
  const num = (v) => number.format(v);
  const STATUS = {
    PASS: { css: 'pass', mark: '✓', text: 'Lulus' },
    FAIL: { css: 'fail', mark: '✕', text: 'Gagal' },
    NA: { css: 'na', mark: '–', text: 'Tidak dinilai' },
  };
  const FIRST_ROWS = 60;
  const MAX_BYTES = 200 * 1048576;

  let file = null;
  let report = null;

  // ---------------------------------------------------------------- komunikasi dengan server

  const query = () => {
    const q = new URLSearchParams({ nama: file.name });
    if ($('status-date').dataset.set) q.set('status', $('status-date').value);
    if ($('target').value) q.set('target', $('target').value);
    return q;
  };

  const post = async (path) => {
    let r;
    try {
      r = await fetch(`${path}?${query()}`, { method: 'POST', body: file });
    } catch {
      throw new Error('Aplikasi tidak merespons. Pastikan jendela CPM masih terbuka, atau pilih ulang filenya.');
    }
    if (!r.ok) {
      const body = await r.json().catch(() => ({}));
      throw new Error(body.error || `Server menjawab ${r.status}.`);
    }
    return r;
  };

  const working = async (job) => {
    $('message').hidden = true;
    $('busy').hidden = false;
    $('result').classList.add('stale');
    try {
      await job();
    } catch (e) {
      $('message').textContent = e.message;
      $('message').hidden = false;
    } finally {
      $('busy').hidden = true;
      $('result').classList.remove('stale');
    }
  };

  const evaluate = () => working(async () => {
    const r = await post('/api/evaluasi');
    show(await r.json());
  });

  const open = (f) => {
    if (f.size > MAX_BYTES) {
      $('message').textContent = `${f.name} berukuran ${num(f.size / 1048576)} MB; batasnya ${MAX_BYTES / 1048576} MB.`;
      $('message').hidden = false;
      return null;
    }
    file = f;
    delete $('status-date').dataset.set;
    $('target').replaceChildren();
    return evaluate();
  };

  const download = (path, extension) => working(async () => {
    const blob = await (await post(path)).blob();
    const a = h('a', {
      href: URL.createObjectURL(blob),
      download: `${file.name.replace(/\.[^.]+$/, '')}-dcma14.${extension}`,
    });
    a.click();
    setTimeout(() => URL.revokeObjectURL(a.href), 60000);
  });

  // ---------------------------------------------------------------- halaman hasil

  const show = (r) => {
    report = r;
    const p = r.project;
    document.title = `Evaluasi DCMA 14: ${p.title}`;
    $('start').hidden = true;
    $('bar').hidden = false;
    $('result').hidden = false;
    $('controls').hidden = !file;
    $('file-name').textContent = p.file;
    $('file-source').textContent = p.source;
    $('status-date').value = p.statusDate;
    renderTargets();

    $('title').textContent = r.path.title;
    $('headline').textContent = r.path.headline;
    $('insights').replaceChildren(...r.path.insights.map((x) => h('li', {}, x)));
    $('figures').replaceChildren(...figures());
    $('notes').replaceChildren(...r.notes.map((x) => h('li', {}, x)));
    $('notes').hidden = r.notes.length === 0;
    $('strip').replaceChildren(...r.checks.map(stripCell));
    renderPath();
    renderActions();
    renderChecks();
    renderExtras();
    $('foot').textContent = `Dievaluasi ${date(r.generatedAt.slice(0, 10))} pukul ${r.generatedAt.slice(11, 16)
      .replace(':', '.')} oleh CPM ${r.version}. Definisi metrik mengikuti DCMA-EA PAM 200.1. Kandidat link adalah usulan `
      + 'dari kedekatan waktu dan WBS; keputusan urutan kerja tetap pada penyusun jadwal.';
  };

  const renderTargets = () => {
    const select = $('target');
    const chosen = select.value;
    const label = (t) => `ID ${t.id} · ${t.task} · ${date(t.finish)}`;
    const t = report.path.target;
    select.replaceChildren(
      h('option', { value: '' }, chosen || !t ? 'Akhir proyek (otomatis)' : `Otomatis: ID ${t.id} · ${t.task}`),
      ...report.targets.map((x) => h('option', { value: x.uid }, label(x))));
    select.value = chosen;
  };

  const figures = () => {
    const { project: p, path, checks } = report;
    const passed = checks.filter((c) => c.status === 'PASS').length;
    const skipped = checks.filter((c) => c.status === 'NA').length;
    const tile = (label, value, note, css) => h('div', {}, h('dt', {}, label), h('dd', {}, value),
      note && h('p', { class: css }, note));
    const against = (v) => (v == null ? ['Jadwal belum punya baseline', null]
      : Math.abs(v) < 0.5 ? ['Sesuai baseline', 'good']
        : v < 0 ? [`${num(-v)} hari kerja lebih lambat dari baseline ${date(path.baseline)}`, 'bad']
          : [`${num(v)} hari kerja lebih cepat dari baseline ${date(path.baseline)}`, 'good']);
    const finish = path.target ? path.target.finish : p.finish;
    // Bila tanggal di file dipaksakan, jangan sajikan sebagai kabar baik.
    const dates = path.hiddenDays >= 1
      ? [tile('Selesai menurut logika', date(path.logicFinish), ...against(path.logicVarianceDays)),
        tile('Selesai di file', date(finish), `Dipaksakan, ${num(path.hiddenDays)} hari kerja lebih awal dari logikanya`)]
      : [tile('Perkiraan selesai', date(finish), ...against(path.varianceDays))];
    return [
      tile('Metrik lulus', `${passed} dari ${checks.length - skipped}`,
        skipped > 0 && `${skipped} metrik tidak dinilai karena datanya tidak ada`),
      ...dates,
      tile('Task di critical path', num(path.rows.length), `MS Project menandai ${num(path.flagged)} task`),
      tile('Progres', `${num(p.percentComplete)}%`, `${num(p.done)} dari ${num(p.open + p.done)} task selesai`),
    ];
  };

  const stripCell = (c) => {
    const s = STATUS[c.status];
    return h('li', {}, h('a', { href: `#m${c.number}`, class: s.css, onclick: () => reveal(c.number) },
      h('span', { class: 'state' }, `${s.mark} ${s.text}`),
      h('span', { class: 'name' }, `${c.number}. ${c.name}`),
      h('span', { class: 'value' }, c.value),
      h('span', { class: 'limit' }, `Batas ${c.threshold}`)));
  };

  const reveal = (number) => {
    const item = $(`m${number}`);
    item.hidden = false;
    item.open = true;
  };

  // ---------------------------------------------------------------- critical path

  let allRows = false;

  const renderPath = () => {
    const { path, project } = report;
    const groups = [];
    if (path.bridge.length) {
      groups.push({ title: 'Rangkaian logika terdekat sebelum titik putus', note: 'tidak menentukan akhir proyek',
        rows: path.bridge, color: 'var(--rest)', slackLabel: 'Longgar ke task berikutnya' });
    }
    const shown = allRows ? path.rows : path.rows.slice(0, FIRST_ROWS);
    if (path.rows.length) {
      groups.push({ title: 'Critical path', note: `${path.rows.length} task`, rows: shown,
        color: 'var(--critical)', links: true });
    }
    const near = allRows ? path.near : path.near.slice(0, 20);
    if (near.length) {
      groups.push({ title: 'Hampir kritis', note: `${path.near.length} task, ruang sampai ${num(path.nearCriticalDays)} hari`,
        rows: near, color: 'var(--near)' });
    }
    const hiddenRows = path.rows.length + path.near.length - shown.length - near.length;

    $('legend').hidden = groups.length < 2;
    $('legend').replaceChildren(
      ...[['Critical path', 'var(--critical)', path.rows.length], ['Hampir kritis', 'var(--near)', near.length],
        ['Hulu titik putus', 'var(--rest)', path.bridge.length]].filter((x) => x[2])
        .map(([text, c]) => h('li', {}, h('i', { style: { '--c': c } }), text)));
    if (!groups.length) {
      $('gantt').replaceChildren(h('p', { class: 'more empty' }, 'Tidak ada sisa pekerjaan yang membentuk critical path.'));
    } else {
      $('gantt').replaceChildren(gantt(groups, path, project), ...(hiddenRows > 0
        ? [h('p', { class: 'more' }, h('button', { type: 'button', onclick: () => { allRows = true; renderPath(); } },
          `Tampilkan ${num(hiddenRows)} task lainnya`))] : []));
    }
    $('compare').replaceChildren(...comparison(path));
  };

  const ROW = 46;
  const GROUP = 40;

  const gantt = (groups, path, project) => {
    const rows = groups.flatMap((g) => g.rows);
    let min = Math.min(...rows.map((r) => time(r.start)));
    let max = Math.max(...rows.map((r) => time(r.finish))) + DAY;
    const margin = (max - min) * 0.2;
    const marks = [];
    const mark = (iso, text) => {
      if (!iso) return;
      const t = time(iso) + DAY;
      if (t < min - margin || t > max + margin) return;
      min = Math.min(min, t);
      max = Math.max(max, t);
      marks.push({ t, text: `${text} ${date(iso)}` });
    };
    mark(project.statusDate, 'Status');
    mark(path.baseline, 'Baseline');
    const pad = (max - min) * 0.015;
    min -= pad;
    max += pad;
    const x = (t) => (100 * (t - min)) / (max - min);

    const y = new Map();
    let top = 0;
    const body = [];
    for (const g of groups) {
      body.push(h('div', { class: 'g-group', role: 'row', style: { height: `${GROUP}px` } },
        h('div', { role: 'cell' }, `${g.title} `, h('span', {}, `(${g.note})`))));
      top += GROUP;
      for (const r of g.rows) {
        if (g.links) y.set(r.uid, { row: r, y: top + ROW / 2 });
        top += ROW;
        body.push(ganttRow(r, g, x));
      }
    }

    const ticks = axis(min, max);
    const lines = h('div', { class: 'g-lines' },
      ticks.map((k) => h('div', { class: 'tick', style: { left: `${x(k.t)}%` } })),
      connectors(path.links, y, x, top),
      marks.map((m, i) => h('div', { class: x(m.t) > 70 ? 'mark left' : 'mark', style: { left: `${x(m.t)}%` } },
        h('span', { style: { top: `${3 + i * 17}px` } }, m.text))));
    const head = h('div', { class: 'g-head', role: 'row' },
      ...['ID', 'Task dan penggeraknya', 'Mulai', 'Selesai', 'Hari', 'Maks. percepatan'].map((t, i) =>
        h('div', { role: 'columnheader', class: ['id', '', '', '', 'num', 'num'][i] }, t)),
      h('div', { class: 'g-axis', role: 'columnheader' },
        ticks.filter((k) => k.label && x(k.t) < 95).map((k) => h('span', { style: { left: `${x(k.t)}%` } }, k.label))));
    return h('div', { class: 'gantt', role: 'table', 'aria-label': 'Critical path' }, head,
      h('div', { class: 'g-body', role: 'rowgroup' },
        h('div', { class: 'g-overlay', 'aria-hidden': 'true' }, lines), body));
  };

  const ganttRow = (r, g, x) => {
    const from = time(r.start);
    const to = time(r.finish) + DAY;
    const mark = r.milestone ? h('div', { class: 'dot-mark', style: { left: `${x(to)}%`, '--c': g.color } })
      : h('div', { class: 'bar-mark', style: { left: `${x(from)}%`, width: `${x(to) - x(from)}%`, '--c': g.color } });
    const facts = [
      ['Jadwal', `${date(r.start)} – ${date(r.finish)}`],
      ['Durasi', `${num(r.days)} hari${r.percent > 0 ? `, progres ${num(r.percent)}%` : ''}`],
      ['Digerakkan', r.drivenBy],
      r.forced && ['Di file', `${r.forced}, lebih awal dari tuntutan logikanya`],
      r.room > 0 && [g.slackLabel || 'Ruang', `${num(r.room)} hari`],
      r.gain != null && ['Percepatan', `akhir proyek maju paling banyak ${num(r.gain)} hari`],
      ['MS Project', r.flagged ? 'ditandai kritis' : 'tidak ditandai kritis'],
    ].filter(Boolean);
    const second = r.room > 0 ? `${g.slackLabel ? 'longgar' : 'ruang'} ${num(r.room)} hari · ${r.drivenBy}` : r.drivenBy;
    return h('div', {
      class: 'g-row', role: 'row', tabindex: '0',
      onpointermove: (e) => tip(e.clientX, e.clientY, r.task, facts),
      onpointerleave: hideTip,
      onfocus: (e) => {
        const b = e.currentTarget.getBoundingClientRect();
        tip(b.left + 60, b.bottom - 8, r.task, facts);
      },
      onblur: hideTip,
    },
    h('div', { class: 'id num', role: 'cell' }, r.id),
    h('div', { class: 'g-task', role: 'cell' },
      h('b', {}, h('span', {}, r.task), r.forced && tag('tanggal dipaksa'), g.links && !r.flagged && tag('tidak ditandai MS Project')),
      h('span', {}, second)),
    h('div', { class: 'date', role: 'cell' }, shortDate(r.start), r.fileStart && h('small', {}, `file ${shortDate(r.fileStart)}`)),
    h('div', { class: 'date', role: 'cell' }, shortDate(r.finish), r.fileFinish && h('small', {}, `file ${shortDate(r.fileFinish)}`)),
    h('div', { class: 'num', role: 'cell' }, r.milestone ? '' : num(r.days)),
    h('div', { class: 'num', role: 'cell' }, r.gain == null ? '' : num(r.gain)),
    h('div', { class: 'g-chart', role: 'cell' }, mark));
  };

  const tag = (text) => h('span', { class: 'tag' }, text);

  const shortDate = (iso) => {
    const d = new Date(time(iso));
    return `${d.getUTCDate()} ${MONTHS[d.getUTCMonth()]} ${String(d.getUTCFullYear()).slice(2)}`;
  };

  /** Garis penghubung link penggerak; koordinat x dalam persen, y dalam piksel. */
  const connectors = (links, y, x, height) => {
    const ns = 'http://www.w3.org/2000/svg';
    const svg = document.createElementNS(ns, 'svg');
    svg.setAttribute('viewBox', `0 0 100 ${height}`);
    svg.setAttribute('preserveAspectRatio', 'none');
    // Tinggi harus sama dengan jumlah tinggi baris; bila tidak, garis makin melenceng ke bawah.
    svg.style.height = `${height}px`;
    for (const l of links) {
      const a = y.get(l.from);
      const b = y.get(l.to);
      if (!a || !b) continue;
      const start = (r) => x(r.milestone ? time(r.finish) + DAY : time(r.start));
      const end = (r) => x(time(r.finish) + DAY);
      const x1 = l.label[0] === 'F' ? end(a.row) : start(a.row);
      const x2 = l.label[1] === 'S' ? start(b.row) : end(b.row);
      const path = document.createElementNS(ns, 'path');
      path.setAttribute('d', `M${x1} ${a.y}V${b.y}H${x2}`);
      svg.append(path);
    }
    return svg;
  };

  const axis = (min, max) => {
    const days = (max - min) / DAY;
    const out = [];
    if (days <= 75) {
      const d = new Date(min);
      let t = Date.UTC(d.getUTCFullYear(), d.getUTCMonth(), d.getUTCDate());
      t += ((8 - new Date(t).getUTCDay()) % 7) * DAY;
      for (; t < max; t += 7 * DAY) {
        const k = new Date(t);
        out.push({ t, label: `${k.getUTCDate()} ${MONTHS[k.getUTCMonth()]}` });
      }
      return thin(out, 8);
    }
    const step = days <= 460 ? 1 : days <= 1400 ? 3 : days <= 2800 ? 6 : 12;
    const first = new Date(min);
    let m = Math.ceil((first.getUTCFullYear() * 12 + first.getUTCMonth() + (first.getUTCDate() > 1 ? 1 : 0)) / step) * step;
    let year = null;
    for (;; m += step) {
      const t = Date.UTC(Math.floor(m / 12), m % 12, 1);
      if (t >= max) break;
      const y = Math.floor(m / 12);
      out.push({ t, label: y === year ? MONTHS[m % 12] : `${MONTHS[m % 12]} ${y}` });
      year = y;
    }
    return thin(out, 9);
  };

  /** Buang sebagian label supaya tidak bertumpuk; garisnya tetap ada. */
  const thin = (ticks, most) => {
    const every = Math.ceil(ticks.length / most);
    return ticks.map((k, i) => (i % every === 0 ? k : { t: k.t }));
  };

  const comparison = (path) => {
    const block = (title, intro, list) => list.length > 0 && h('div', {}, h('h3', {}, `${title} (${num(list.length)})`),
      h('p', {}, intro), limited(list, 12, (rows) => table(['ID', 'Task', 'Alasan'], rows.map((m) => [
        m.id, [m.task, h('small', {}, m.group)], m.reason]), 'reasons'), 'task'));
    const parts = [
      block('Ditandai kritis, tetapi bukan penentu', 'Mempercepat task ini tidak memajukan akhir proyek.', path.falseCritical),
      block('Penentu, tetapi tidak ditandai', 'Task ini luput bila hanya melihat warna merah di MS Project.', path.hidden),
    ].filter(Boolean);
    return parts.length ? [h('div', { class: 'compare' }, parts)] : [];
  };

  // ---------------------------------------------------------------- tabel

  const table = (heads, rows, css) => h('div', { class: 'table-wrap' }, h('table', { class: css },
    h('thead', {}, h('tr', {}, heads.map((x) => h('th', { scope: 'col' }, x)))),
    h('tbody', {}, rows.map((r) => h('tr', {}, r.map((c, i) => h('td', { class: i === 0 && 'id' }, c)))))));

  /** Tampilkan sebagian dulu, dengan tombol untuk melihat semuanya. */
  const limited = (list, first, draw, noun) => {
    const box = h('div', {});
    box.append(draw(list.slice(0, first)));
    if (list.length > first) {
      const button = h('button', { type: 'button', onclick: () => box.replaceChildren(draw(list)) },
        `Tampilkan semua ${num(list.length)} ${noun}`);
      box.append(h('p', { class: 'more', style: { 'margin-left': '0' } }, button));
    }
    return box;
  };

  // ---------------------------------------------------------------- rencana perbaikan

  const PHASES = {
    1: ['Dahulukan', 'Sebelum ini beres, tanggal selesai dan critical path belum bisa dipercaya.'],
    2: ['Berikutnya', 'Membereskan float dan urutan kerja.'],
    3: ['Setelah itu', 'Mutu dan keterbacaan jadwal.'],
  };

  const renderActions = () => {
    const phases = [1, 2, 3].map((p) => [p, report.actions.filter((a) => a.priority === p)]).filter((x) => x[1].length);
    $('actions').replaceChildren(...(phases.length ? phases.map(([p, list]) => h('div', { class: 'phase' },
      h('header', {}, h('h3', {}, PHASES[p][0]), h('p', {}, PHASES[p][1])),
      h('ol', {}, list.map((a) => {
        const m = /^Metrik (\d+)$/.exec(a.ref);
        return h('li', {}, h('h3', {}, a.title), h('p', {}, a.why), h('p', { class: 'how' }, a.how),
          m && h('a', { href: `#m${m[1]}`, onclick: () => reveal(m[1]) }, 'Lihat daftar task'));
      })))) : [h('p', { class: 'empty' }, 'Tidak ada yang perlu diperbaiki. Semua metrik yang dinilai lulus.')]));
  };

  // ---------------------------------------------------------------- metrik

  const matcher = () => {
    const words = $('search').value.trim().toLowerCase().split(/\s+/).filter(Boolean);
    const onlyPath = $('only-path').checked;
    const active = words.length > 0 || onlyPath;
    return [active, (f) => (!onlyPath || f.critical)
      && words.every((w) => `${f.id} ${f.task} ${f.group}`.toLowerCase().includes(w))];
  };

  const renderChecks = () => {
    const wasOpen = new Set([...document.querySelectorAll('.check-item[open]')].map((e) => e.id));
    const [filtering, match] = matcher();
    $('checks').replaceChildren(...report.checks.map((c) => {
      const s = STATUS[c.status];
      const found = c.findings.filter(match);
      const id = `m${c.number}`;
      return h('details', {
        class: 'check-item', id, open: filtering ? found.length > 0 : wasOpen.has(id),
        hidden: filtering && found.length === 0,
      },
      h('summary', {}, h('span', { class: 'no' }, c.number),
        h('span', { class: 'name' }, c.name, c.title !== c.name && h('small', {}, c.title)),
        h('span', { class: `badge ${s.css}` }, c.status === 'NA' ? s.text : `${s.mark} ${s.text} · ${c.value}`),
        h('span', { class: 'res' }, c.result)),
      h('div', { class: 'body' },
        !filtering && h('p', {}, c.meaning),
        !filtering && c.advice.length > 0 && h('ul', {}, c.advice.map((a) => h('li', {}, a))),
        found.length > 0 && limited(found, 50, (rows) => table(['ID', 'Task', 'Masalah', 'Saran'], rows.map((f) => [
          f.id, [f.task, f.critical && tag('critical path'),
            h('small', {}, f.group)], f.issue, f.fix]), 'findings'), 'temuan')));
    }));
    if (filtering && !report.checks.some((c) => c.findings.some(match))) {
      $('checks').append(h('p', { class: 'empty' }, 'Tidak ada temuan yang cocok dengan pencarian ini.'));
    }
  };

  const renderExtras = () => {
    $('extra').hidden = report.extras.length === 0;
    $('extras').replaceChildren(...report.extras.map((e) => h('details', { class: 'extra-item' },
      h('summary', {}, h('b', {}, `${e.title} (${num(e.count)})`), h('span', {}, e.meaning)),
      h('div', { class: 'body' }, h('p', {}, e.fix),
        limited(e.items, 50, (rows) => table(['ID', 'Task', 'Keterangan'], rows.map((i) => [i.id, i.task, i.detail])),
          'task')))));
  };

  // ---------------------------------------------------------------- tooltip

  const tip = (x, y, title, facts) => {
    const t = $('tip');
    t.replaceChildren(h('b', {}, title), ...facts.map(([k, v]) => h('div', {}, h('span', {}, k), h('span', {}, v))));
    t.hidden = false;
    const b = t.getBoundingClientRect();
    t.style.left = `${Math.max(8, Math.min(x + 16, innerWidth - b.width - 12))}px`;
    t.style.top = `${y + 20 + b.height > innerHeight ? Math.max(8, y - b.height - 14) : y + 20}px`;
  };
  const hideTip = () => { $('tip').hidden = true; };

  // ---------------------------------------------------------------- kejadian

  $('file').addEventListener('change', (e) => { if (e.target.files[0]) open(e.target.files[0]); e.target.value = ''; });
  $('again').addEventListener('click', () => $('file').click());
  $('sample').addEventListener('click', () => working(async () => {
    const r = await fetch('/contoh.xml');
    await open(new File([await r.blob()], 'Contoh GI 150 kV.xml'));
  }));
  $('status-date').addEventListener('change', (e) => {
    if (!e.target.value) return;
    e.target.dataset.set = '1';
    evaluate();
  });
  $('target').addEventListener('change', evaluate);
  $('excel').addEventListener('click', () => download('/api/excel', 'xlsx'));
  $('html').addEventListener('click', () => download('/api/laporan', 'html'));
  $('print').addEventListener('click', () => print());
  $('search').addEventListener('input', renderChecks);
  $('only-path').addEventListener('change', renderChecks);
  addEventListener('scroll', hideTip, { passive: true });

  let printed = [];
  addEventListener('beforeprint', () => {
    printed = [...document.querySelectorAll('details:not([open])')].filter((d) => d.querySelector('.badge.fail, table'));
    printed.forEach((d) => { d.open = true; });
  });
  addEventListener('afterprint', () => printed.forEach((d) => { d.open = false; }));

  const embedded = JSON.parse($('data').textContent);
  if (embedded) {
    show(embedded);
  } else {
    $('start').hidden = false;
    const drop = $('drop');
    for (const type of ['dragenter', 'dragover']) {
      addEventListener(type, (e) => { e.preventDefault(); drop.classList.add('over'); });
    }
    addEventListener('dragleave', (e) => { if (!e.relatedTarget) drop.classList.remove('over'); });
    addEventListener('drop', (e) => {
      e.preventDefault();
      drop.classList.remove('over');
      if (e.dataTransfer.files[0]) open(e.dataTransfer.files[0]);
    });
  }
}
