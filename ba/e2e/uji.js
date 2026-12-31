// Uji antarmuka Cek BA di browser sungguhan. Pemakaian: node ba/e2e/uji.js <alamat> [folder tangkapan layar]
// Aplikasinya dijalankan dengan Ollama tiruan (lihat FakeOllama), jadi tidak butuh model.
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { createRequire } = require('node:module');
// Playwright dipasang sekali untuk kedua aplikasi, di folder e2e milik CPM.
const { chromium } = createRequire(path.join(__dirname, '../../e2e/package.json'))('playwright');

const [url, shots] = process.argv.slice(2);

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'ba-e2e-'));
  const browser = await chromium.launch();
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 }, acceptDownloads: true });
  const page = await context.newPage();
  const problems = [];
  const outside = [];
  page.on('pageerror', (e) => problems.push(String(e)));
  page.on('console', (m) => { if (m.type() === 'error' && !/status of 422/.test(m.text())) problems.push(m.text()); });
  page.on('request', (r) => { if (!/^(blob:|data:)/.test(r.url()) && !r.url().startsWith(url)) outside.push(r.url()); });
  const text = (selector) => page.locator(selector).innerText();
  const shot = async (name, full = true) => { if (shots) await page.screenshot({ path: path.join(shots, `ba-${name}.png`),
      fullPage: full }); };
  const settled = () => page.waitForFunction(() => document.querySelector('#work').hidden
      && !document.querySelector('#result').hidden);
  const step = async (name, job) => {
    await job();
    console.log(`  ok  ${name}`);
  };

  await page.goto(url);
  await step('layar awal menawarkan model Qwen yang terpasang', async () => {
    await page.waitForSelector('#model');
    assert.match(await text('#engine'), /Qwen siap/);
    assert.equal(await page.inputValue('#model'), 'qwen3.5:2b');
    assert.ok(!(await text('body')).includes('null'));
    await shot('awal');
  });

  await step('file yang salah ditolak dengan pesan jelas', async () => {
    const wrong = path.join(dir, 'catatan.pdf');
    fs.writeFileSync(wrong, 'ini bukan PDF');
    await page.setInputFiles('#file', wrong);
    await page.waitForSelector('#message:not([hidden])');
    assert.match(await text('#message'), /Format tidak dikenali/);
    await page.click('#again');
  });

  await step('contoh digital menunjukkan keempat kesalahan yang ditanam', async () => {
    await page.click('#sample-digital');
    await settled();
    assert.match(await text('#title'), /^4 angka perlu diperbaiki/);
    assert.equal(await page.locator('.finding').count(), 4);
    assert.match(await text('#findings'), /tidak ikut dijumlahkan/);
    assert.match(await text('#findings'), /tampaknya tertukar/);
    assert.equal(await page.locator('.sheet td.wrong').count(), 4);
    for (const img of await page.locator('.strip').all()) assert.ok(await img.evaluate((e) => e.decode()
        .then(() => e.naturalWidth > 50)));
    await shot('digital');
  });

  await step('sel bisa diperiksa dengan gambar aslinya, dibetulkan, dan dihitung ulang', async () => {
    await page.locator('.sheet td.wrong', { hasText: '4,00' }).click();
    assert.match(await text('#panel'), /Tertulis 4,00, seharusnya 3,00/);
    assert.ok(await page.locator('.view img').evaluate((e) => e.decode().then(() => e.naturalWidth > 50)));
    assert.equal(await page.locator('.sheet td.linked').count() > 1, true, 'sel yang ikut dihitung disorot');
    await shot('panel', false);
    await page.fill('#panel input', '3,00');
    await page.click('#panel button[type="submit"]');
    await page.waitForFunction(() => document.querySelector('#title').textContent.startsWith('3 angka'));
    assert.equal(await page.locator('.sheet td.edited').count(), 1);
    await page.keyboard.press('Escape');
    assert.ok(!(await page.locator('#panel').isVisible()));
  });

  await step('arti kolom bisa diganti', async () => {
    const before = await text('#headline');
    await page.locator('.sheet th.role button').nth(9).click();
    await page.selectOption('#panel select', 'OTHER|NONE|NONE');
    await page.waitForFunction((t) => document.querySelector('#headline').textContent !== t, before);
    assert.equal(await page.locator('th.role.pinned').count(), 1);
    await page.selectOption('#panel select', '');
    await page.waitForFunction((t) => document.querySelector('#headline').textContent === t, before);
    await page.keyboard.press('Escape');
  });

  await step('tabel bisa dijelajahi dengan papan ketik', async () => {
    await page.locator('.sheet td').first().focus();
    await page.keyboard.press('ArrowDown');
    await page.keyboard.press('ArrowRight');
    assert.equal(await page.evaluate(() => `${document.activeElement.dataset.r},${document.activeElement.dataset.c}`), '1,1');
    await page.keyboard.press('Enter');
    assert.ok(await page.locator('#panel').isVisible());
    await page.keyboard.press('Escape');
  });

  let report;
  await step('Excel dan laporan HTML bisa diunduh', async () => {
    const save = async (button) => {
      const [d] = await Promise.all([page.waitForEvent('download'), page.click(button)]);
      const to = path.join(dir, d.suggestedFilename());
      await d.saveAs(to);
      return to;
    };
    assert.equal(fs.readFileSync(await save('#excel')).subarray(0, 2).toString(), 'PK');
    report = await save('#html');
  });

  await step('pindaian dibaca Qwen, dibaca ulang, dan dicocokkan dengan suratnya', async () => {
    await page.click('#again');
    await page.click('#sample-scan');
    await page.waitForFunction(() => document.querySelector('#work').hidden
        && document.querySelector('#file-name').textContent.includes('pindaian')
      && !document.querySelector('#result').hidden, null, { timeout: 60000 });
    assert.match(await text('#title'), /^1 angka perlu diperbaiki/);
    assert.match(await text('#findings'), /77,9385/);
    assert.match(await text('#findings'), /Dibaca Qwen dua kali/);
    assert.match(await text('#claims'), /total itu sendiri tidak cocok/);
    assert.match(await text('#file-source'), /1 pindaian, dibaca qwen3\.5:2b/);
    await page.locator('.sheet td', { hasText: '1,4406' }).click();
    assert.match(await text('#panel'), /Bacaan lain: “1,4906”/);
    await page.keyboard.press('Escape');
    await shot('pindaian');
  });

  await step('laporan HTML terbuka sendiri tanpa server', async () => {
    const offline = await browser.newContext({ offline: true, viewport: { width: 390, height: 844 } });
    const p = await offline.newPage();
    p.on('pageerror', (e) => problems.push(String(e)));
    await p.goto(`file://${report}`);
    await p.waitForSelector('#result:not([hidden])');
    assert.equal(await p.locator('.finding').count(), 3);
    assert.ok(await p.locator('.strip').first().evaluate((e) => e.decode().then(() => e.naturalWidth > 50)),
        'gambar bukti ikut tersimpan');
    assert.ok(!(await p.locator('#controls').isVisible()));
    await p.locator('.sheet td').nth(3).click();
    assert.equal(await p.locator('#panel form').count(), 0, 'laporan tidak bisa diubah');
    assert.ok(await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'tidak melebar di ponsel');
    if (shots) await p.screenshot({ path: path.join(shots, 'ba-ponsel.png') });
    await offline.close();
  });

  assert.deepEqual(problems, [], 'tidak ada galat di konsol browser');
  assert.deepEqual(outside, [], 'halaman tidak menghubungi alamat lain');
  console.log('Semua uji antarmuka lolos.');
  await browser.close();
  fs.rmSync(dir, { recursive: true, force: true });
})().catch((e) => {
  console.error(e);
  process.exit(1);
});
