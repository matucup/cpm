// Uji antarmuka di browser sungguhan. Pemakaian: node e2e/uji.js <alamat> <file .mpp asli> [folder tangkapan layar]
'use strict';
const assert = require('node:assert/strict');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');
const { chromium } = require('playwright');

const [url, mpp, shots] = process.argv.slice(2);
const settled = '#result:not([hidden]):not(.stale)';

(async () => {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'cpm-e2e-'));
  const browser = await chromium.launch();
  const context = await browser.newContext({ viewport: { width: 1440, height: 900 }, acceptDownloads: true });
  const page = await context.newPage();
  const problems = [];
  const outside = [];
  page.on('pageerror', (e) => problems.push(String(e)));
  page.on('console', (m) => { if (m.type() === 'error' && !/status of 422/.test(m.text())) problems.push(m.text()); });
  page.on('request', (r) => { if (!/^(blob:|data:)/.test(r.url()) && !r.url().startsWith(url)) outside.push(r.url()); });
  const text = (selector) => page.locator(selector).innerText();
  const shot = async (name) => { if (shots) await page.screenshot({ path: path.join(shots, `${name}.png`), fullPage: true }); };

  const step = async (name, job) => {
    await job();
    console.log(`  ok  ${name}`);
  };

  await page.goto(url);
  await step('file yang salah ditolak dengan pesan jelas', async () => {
    const wrong = path.join(dir, 'catatan.mpp');
    fs.writeFileSync(wrong, 'ini bukan jadwal');
    await page.setInputFiles('#file', wrong);
    await page.waitForSelector('#message:not([hidden])');
    assert.match(await text('#message'), /Format tidak dikenali/);
  });

  await step('jadwal contoh menampilkan critical path sebenarnya', async () => {
    await page.click('#sample');
    await page.waitForSelector(settled);
    assert.match(await text('#title'), /53 hari lebih cepat/);
    assert.equal(await page.locator('#strip li').count(), 14);
    assert.equal(await page.locator('.g-row').count(), 12);
    assert.ok(await page.locator('.g-lines path').count() >= 12, 'garis penghubung tergambar');
    const box = await page.locator('.bar-mark').first().boundingBox();
    assert.ok(box.width > 20 && box.height === 14, 'batang Gantt tergambar');
    await shot('contoh');
  });

  await step('titik selesai bisa diganti', async () => {
    const energize = await page.locator('#target option', { hasText: 'ID 43' }).getAttribute('value');
    await page.selectOption('#target', energize);
    await page.waitForFunction(() => document.querySelector('#headline').textContent.includes('Energize'));
    await page.waitForSelector(settled);
    assert.ok(!(await text('#gantt')).includes('Demobilisasi'));
    await page.selectOption('#target', '');
    await page.waitForFunction(() => document.querySelector('#headline').textContent.includes('Serah terima'));
  });

  await step('status date bisa diganti', async () => {
    await page.fill('#status-date', '2026-01-05');
    await page.locator('#status-date').blur();
    await page.waitForFunction(() => document.querySelectorAll('#strip .na').length >= 2);
    await page.waitForSelector(settled);
  });

  await step('pencarian menyaring temuan', async () => {
    await page.fill('#search', 'panel proteksi');
    const visible = await page.locator('.check-item:not([hidden])').count();
    assert.ok(visible > 0 && visible < 14);
    assert.ok((await text('#checks')).includes('Pengadaan panel proteksi'));
    await page.fill('#search', 'tidak ada task seperti ini');
    assert.match(await text('#checks'), /Tidak ada temuan yang cocok/);
    await page.fill('#search', '');
    assert.equal(await page.locator('.check-item:not([hidden])').count(), 14);
  });

  await step('tooltip muncul lewat tetikus dan keyboard', async () => {
    await page.locator('.g-row').first().hover();
    assert.match(await text('#tip'), /Digerakkan/);
    await page.mouse.move(2, 2);
    await page.locator('.g-row').nth(1).focus();
    assert.ok(await page.locator('#tip').isVisible());
  });

  await step('file .mpp asli dari MS Project terbaca', async () => {
    await page.setInputFiles('#file', mpp);
    await page.waitForFunction((n) => document.querySelector('#file-name').textContent === n, path.basename(mpp));
    await page.waitForSelector(settled);
    assert.match(await text('#file-source'), /^MPP \(Microsoft Project/);
    assert.ok(await page.locator('.g-row').count() > 5);
    await shot('mpp-asli');
  });

  let report;
  await step('Excel dan laporan HTML bisa diunduh', async () => {
    const save = async (button) => {
      const [d] = await Promise.all([page.waitForEvent('download'), page.click(button)]);
      const to = path.join(dir, d.suggestedFilename());
      await d.saveAs(to);
      return to;
    };
    const excel = await save('#excel');
    assert.ok(excel.endsWith('-dcma14.xlsx'));
    assert.equal(fs.readFileSync(excel).subarray(0, 2).toString(), 'PK');
    await page.waitForSelector(settled);
    report = await save('#html');
    assert.ok(report.endsWith('-dcma14.html'));
  });

  await step('laporan HTML terbuka sendiri tanpa server', async () => {
    const offline = await browser.newContext({ offline: true, viewport: { width: 390, height: 844 } });
    const p = await offline.newPage();
    p.on('pageerror', (e) => problems.push(String(e)));
    await p.goto(`file://${report}`);
    await p.waitForSelector('#result:not([hidden])');
    assert.equal(await p.locator('#strip li').count(), 14);
    assert.ok(!(await p.locator('#controls').isVisible()));
    assert.ok(await p.evaluate(() => document.documentElement.scrollWidth <= innerWidth), 'tidak melebar di ponsel');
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
