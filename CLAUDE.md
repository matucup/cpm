# Panduan untuk agen

Aplikasi Java 17 untuk mengevaluasi jadwal Microsoft Project (DCMA 14) dan menelusuri critical path sebenarnya.
Pengguna berbahasa Indonesia: teks antarmuka, dokumentasi, komentar, dan pesan galat ditulis dalam Bahasa Indonesia; nama di
kode dalam bahasa Inggris.

## Perintah

- `./mvnw verify`: bangun dan uji (kompilasi memakai `-Werror`).
- `scripts/ambil-korpus.sh korpus && MPP_CORPUS=korpus ./mvnw verify`: termasuk uji terhadap file `.mpp` asli. Wajib
  dijalankan setiap kali paket `engine` atau `io` diubah.
- `java -jar target/cpm.jar web --port 8099 --tanpa-browser`, lalu `node e2e/uji.js http://127.0.0.1:8099/ <file.mpp>`: uji browser.
- `./mvnw test -Dtest=SampleScheduleTest -Dtulis.contoh=true`: tulis ulang jadwal contoh setelah `SampleSchedule` diubah.

## Peta kode

- `io/ScheduleReader`: file ke `model/Schedule`. Satu-satunya tempat (selain uji) yang mengenal MPXJ.
- `engine/Engine`: menghitung ulang tanggal, dikalibrasi ke tanggal di file. Dua tampilan: `file()` untuk metrik DCMA,
  `logic()` (tanggal paksaan dilunakkan) untuk critical path.
- `engine/CriticalPath`, `DelayTest`, `FloatCauses`: penelusuran jalur, uji 600 hari, asal float negatif.
- `dcma/Dcma14`: 14 metrik beserta sarannya. `report/Analyzer`: menyusun `Report` untuk HTML, Excel, Markdown, dan JSON.
- `resources/web`: antarmuka tanpa pustaka luar; halaman yang sama dipakai aplikasi dan laporan HTML mandiri.

## Aturan

- Jangan pernah memasukkan jadwal proyek nyata ke repositori, uji, atau catatan. Pakai `SampleSchedule`.
- Jangan melonggarkan `MppCorpusTest` supaya lolos. Selisih di sana hampir selalu berarti bug di mesin.
- Teks dari file jadwal tidak dipercaya: di JavaScript masuk lewat `h()` (node teks), tidak pernah lewat `innerHTML`.
- Halaman tidak boleh memuat apa pun dari internet.
- Metrik DCMA dilaporkan sesuai definisi resminya walaupun hasilnya menyesatkan; penjelasannya ditambahkan di teks hasil.
