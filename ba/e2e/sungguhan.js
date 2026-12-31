// Menjalani langkah pemasangan di laptop baru, dengan Ollama dan Qwen sungguhan: aplikasi dibuka sebelum Ollama ada,
// Qwen diunduh lewat tombolnya, lalu contoh pindaian dibaca. Pemakaian: node ba/e2e/sungguhan.js <alamat> [folder gambar]
'use strict';
const assert = require('node:assert/strict');
const path = require('node:path');
const { createRequire } = require('node:module');
const { chromium } = createRequire(path.join(__dirname, '../../e2e/package.json'))('playwright');

const [url, shots] = process.argv.slice(2);
const MINUTE = 60_000;

(async () => {
  const browser = await chromium.launch();
  // Ruang yang tersisa di browser pada laptop 1366 x 768.
  const page = await (await browser.newContext({ viewport: { width: 1366, height: 650 }, deviceScaleFactor: 1.5 })).newPage();
  const problems = [];
  page.on('pageerror', (e) => problems.push(String(e)));
  let from = Date.now();
  const stage = async (name, title) => {
    if (shots) await page.screenshot({ path: path.join(shots, `${name}.png`) });
    console.log(`  ok  ${title} (${Math.round((Date.now() - from) / 1000)} detik)`);
    from = Date.now();
  };
  const engine = (text, minutes) => page.waitForFunction((t) => document.querySelector('#engine').innerText.includes(t), text,
      { timeout: minutes * MINUTE });

  await page.goto(url);
  await engine('Qwen belum siap', 1);
  await stage('1-sebelum-ollama', 'aplikasi terbuka dan memberi tahu bahwa Ollama belum ada');

  await engine('Tinggal mengunduh Qwen', 20);
  await stage('2-ollama-terpasang', 'Ollama yang baru dipasang dikenali tanpa memuat ulang halaman');

  await page.getByRole('button', { name: 'Unduh Qwen' }).click();
  await page.waitForFunction(() => /[1-9]\d?% dari berkas/.test(document.querySelector('#engine').innerText), null,
      { timeout: 5 * MINUTE });
  // Batangnya bergerak perlahan ke posisi barunya.
  await page.waitForTimeout(600);
  await stage('3-mengunduh-qwen', 'kemajuan unduhan terlihat');

  await engine('Qwen siap membaca hasil pindai', 30);
  await stage('4-qwen-siap', 'Qwen selesai diunduh dan langsung terpilih');

  await page.click('#sample-scan');
  await page.waitForFunction(() => /\d+ dari \d+ sel terbaca/.test(document.querySelector('#work').innerText), null,
      { timeout: 10 * MINUTE });
  await stage('5-membaca', 'pindaian mulai terbaca');
  await page.waitForFunction(() => document.querySelector('#work').hidden && !document.querySelector('#result').hidden, null,
      { timeout: 20 * MINUTE });
  await stage('6-hasil', 'pindaian selesai diperiksa');

  const result = await page.locator('#result').innerText();
  assert.match(result, /78,9385/, 'angka yang salah di contoh terbaca apa adanya');
  assert.match(result, /77,9385/, 'nilai yang seharusnya dihitung');
  assert.deepEqual(problems, []);
  await browser.close();
  console.log('Pemasangan dari awal sampai hasil pindai terbaca berhasil.');
})().catch((e) => {
  console.error(e);
  process.exit(1);
});
