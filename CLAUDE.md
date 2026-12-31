# Panduan untuk agen

Dua aplikasi Java 17 yang berdiri sendiri: CPM (akar repositori) mengevaluasi jadwal Microsoft Project (DCMA 14) dan menelusuri
critical path sebenarnya; Cek BA (folder `ba`) memeriksa hitungan lampiran progres berita acara.
Pengguna berbahasa Indonesia: teks antarmuka, dokumentasi, komentar, dan pesan galat ditulis dalam Bahasa Indonesia; nama di
kode dalam bahasa Inggris.

## Perintah

- `./mvnw verify`: bangun dan uji (kompilasi memakai `-Werror`).
- `scripts/ambil-korpus.sh korpus && MPP_CORPUS=korpus ./mvnw verify`: termasuk uji terhadap file `.mpp` asli. Wajib
  dijalankan setiap kali paket `engine` atau `io` diubah.
- `java -jar target/cpm.jar web --port 8099 --tanpa-browser`, lalu `node e2e/uji.js http://127.0.0.1:8099/ <file.mpp>`: uji browser.
- `./mvnw test -Dtest=SampleScheduleTest -Dtulis.contoh=true`: tulis ulang jadwal contoh setelah `SampleSchedule` diubah.
- `./mvnw -f ba/pom.xml verify`: bangun dan uji Cek BA. Uji browsernya butuh Ollama tiruan; langkahnya ada di
  `.github/workflows/ba.yml`.
- `./mvnw -f ba/pom.xml test -Dtest=SampleBaTest -Dtulis.contoh=true`: tulis ulang berkas contoh setelah `SampleBa` diubah.
- Tulis `[laptop]` di pesan commit untuk menguji pemasangan di Windows dengan Ollama dan Qwen sungguhan (`ba/e2e/sungguhan.js`).

## Peta kode

- `io/ScheduleReader`: file ke `model/Schedule`. Satu-satunya tempat (selain uji) yang mengenal MPXJ.
- `engine/Engine`: menghitung ulang tanggal, dikalibrasi ke tanggal di file. Dua tampilan: `file()` untuk metrik DCMA,
  `logic()` (tanggal paksaan dilunakkan) untuk critical path.
- `engine/CriticalPath`, `DelayTest`, `FloatCauses`: penelusuran jalur, uji 600 hari, asal float negatif.
- `dcma/Dcma14`: 14 metrik beserta sarannya. `report/Analyzer`: menyusun `Report` untuk HTML, Excel, Markdown, dan JSON.
- `resources/web`: antarmuka tanpa pustaka luar; halaman yang sama dipakai aplikasi dan laporan HTML mandiri.

Cek BA, di `ba/src/main/java/io/github/matucup/ba`:

- `agent/Inspector`: alur utama. Temukan tabel, baca, periksa, baca ulang sel yang membuat hitungan tidak cocok.
- `pdf/PdfFile`: PDF atau foto ke gambar halaman dan hurufnya. `vision/GridFinder`: garis menjadi kerangka tabel, tanpa AI.
- `read/GridReader`: potongan gambar ke Qwen dan pencocokan jawabannya. `read/Ollama`: satu-satunya yang mengenal Ollama.
- `table`: tabel, arti kolom (`Headings`), jenjang baris (`Outline`), dan angka (`Numbers`).
- `check/Rulebook`: rumus yang seharusnya berlaku. `check/Auditor`: menunjuk sel yang salah dan menduga sebabnya.

## Aturan

- Jangan pernah memasukkan jadwal proyek nyata ke repositori, uji, atau catatan. Pakai `SampleSchedule`.
- Jangan melonggarkan `MppCorpusTest` supaya lolos. Selisih di sana hampir selalu berarti bug di mesin.
- Teks dari file jadwal tidak dipercaya: di JavaScript masuk lewat `h()` (node teks), tidak pernah lewat `innerHTML`.
- Halaman tidak boleh memuat apa pun dari internet.
- Berita acara nyata juga tidak boleh masuk ke repositori, uji, atau catatan, termasuk angka-angkanya. Pakai `SampleBa`.
- Qwen hanya membaca. Jangan memintanya berhitung, dan jangan pernah menyebut angka yang diharapkan di perintahnya.
- Metrik DCMA dilaporkan sesuai definisi resminya walaupun hasilnya menyesatkan; penjelasannya ditambahkan di teks hasil.
