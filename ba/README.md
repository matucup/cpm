# Cek BA: periksa hitungan lampiran progres berita acara

Aplikasi lokal yang membaca lampiran progres sebuah berita acara (BA), menyusunnya menjadi tabel, lalu menghitung ulang setiap
angkanya. Hasilnya bukan hanya "salah", tetapi sel mana yang salah, berapa seharusnya, dan dugaan penyebabnya.

- **PDF digital** (hasil cetak dari Excel atau Word) dibaca langsung dari teks di dalamnya, tanpa AI.
- **Hasil pindai yang belum di-OCR dan foto** dibaca oleh **Qwen** lewat Ollama, di komputer yang sama.

![Hasil pemeriksaan](../docs/cek-ba.png)

## Memulai

**Windows: ikuti [panduan pemasangan bergambar](../docs/memasang-cek-ba.md).** Ringkasnya:

1. Buka tab **Actions**, pilih *Cek BA* yang terakhir berhasil, unduh artifact `cek-ba-windows`, ekstrak, lalu jalankan `CekBA.exe`. Java
   sudah disertakan. Di macOS dan Linux: unduh `cek-ba-jar`, lalu `java -jar cek-ba.jar` (Java 17 atau lebih baru).
2. Untuk membaca hasil pindai, pasang [Ollama](https://ollama.com/download). Lewati langkah ini bila BA Anda selalu PDF digital.
3. Di halaman yang terbuka, klik **Unduh Qwen** (sekali saja), lalu pilih file BA.

| Model | Ukuran | Kapan dipakai |
|---|---:|---|
| `qwen3.5:2b` | 2,7 GB | Bawaan, dan yang paling banyak diuji. Laptop biasa tanpa kartu grafis |
| `qwen3.5:4b` | 3,3 GB | Pada dua bahan uji hasilnya sama dengan `2b`, tetapi hampir tiga kali lebih lama di prosesor |
| `qwen3.5:9b` | 6,6 GB | Untuk kartu grafis 8 GB ke atas. Belum diuji di aplikasi ini |

Untuk banyak file sekaligus: `java -jar cek-ba.jar periksa BA-Juni.pdf BA-Juli.pdf --keluar hasil`.

## Yang diperiksa

| Hubungan | Contoh kolom |
|---|---|
| s.d. periode ini = s.d. periode lalu + periode ini | volume, bobot, progres, nilai |
| Jumlah harga = volume × harga satuan | BoQ |
| Bobot = jumlah harga ÷ total × 100, dan jumlah bobot = 100 | terhadap kontrak, terhadap bagiannya |
| Progres item = volume terpasang ÷ volume kontrak, atau progres kontrak ÷ bobot | "% penyelesaian", "prosentase bobot sub BoQ" |
| Progres terhadap kontrak = bobot × progres item | "bobot prestasi" |
| Nilai induk, subtotal, dan total = jumlah rinciannya | A = A.1 + A.2 + …; PPN |
| Sisa, deviasi, dan total pengadaan + transportasi + pemasangan | |
| Progres kumulatif ≤ 100% dan volume terpasang ≤ volume kontrak | |
| Persentase di surat BA = total di lampirannya | "telah mencapai 78,94%" |

**Pembulatan tidak dianggap salah.** Batas selisihnya dihitung dari jumlah desimal yang tercetak di setiap sel. Selisih 0,0003 pada
angka berdesimal empat tetap ketahuan, sedangkan 33,33 + 33,33 + 33,34 = 100 tidak.

**Arti kolom ditebak dari judulnya** dan ditampilkan di bawah setiap judul. Bila keliru, klik untuk menggantinya; semua rumus dihitung
ulang saat itu juga.

## Mengapa Qwen tidak ikut menghitung

Model bahasa sering salah berhitung, dan lebih buruk lagi, cenderung "membaca" angka yang masuk akal walaupun yang tercetak berbeda.
Karena itu tugasnya dibatasi pada membaca, dan pekerjaannya selalu diuji:

1. Letak baris dan kolom ditentukan dari garis tabel, bukan oleh Qwen. Tanda strip dikenali dari bentuknya.
2. Qwen menyalin isi sel dari potongan gambar. Jumlah dan panjang jawabannya dicocokkan dengan tinta yang terlihat; yang janggal
   dibaca ulang, begitu juga angka yang jumlah desimalnya berbeda dari kolomnya.
3. Semua rumus dihitung dengan program biasa.
4. Bila ada yang tidak cocok, sel terkait **dibaca ulang dari gambar yang diperbesar** sebelum dokumennya dinyatakan salah. Bila dua
   bacaan berbeda, bacaan ketiga yang memutuskan.
5. Qwen tidak pernah diberi tahu angka yang diharapkan.

Yang masih meragukan ditandai "perlu dicek", dan setiap sel bisa diklik untuk melihat potongan gambar aslinya.

## Seberapa akurat

Diukur dengan `qwen3.5:2b`, model terkecil, di mesin 4 vCPU tanpa kartu grafis:

| Bahan | Hasil | Waktu |
|---|---|---:|
| Rekap bulanan 72 baris × 14 kolom, pindaian kantor tanpa OCR | 470 dari 471 hubungan hitung cocok; satu yang tidak cocok memang salah di dokumennya | 9 menit |
| Daftar volume 102 baris × 8 kolom, tiga halaman pindaian kantor tanpa OCR | 81 dari 81 angka dan 85 dari 85 satuan benar; tiga nomor item kehilangan satu titik | 11 menit |
| Rekap 22 baris × 21 kolom, huruf 4 pt, PDF digital yang dijadikan pindaian 300 dpi miring dan berderau | 340 dari 340 angka benar; temuannya sama persis dengan versi digitalnya | 12 menit |
| Berita acara contoh (tombol "hasil pindai") | 42 dari 42 sel benar, kesalahan yang ditanam ditemukan | 41 detik |

Kira-kira 0,7 sampai 1,6 detik per sel; dengan kartu grafis seharusnya jauh lebih cepat, tetapi belum diukur. PDF digital selesai dalam
hitungan detik.

Kesalahan yang tersisa ada di teks, bukan di angka: satu dua huruf pada uraian, titik pada nomor item, atau salah ketik di dokumen
yang ikut "dibetulkan". Teks tidak punya rumus pembanding, jadi kesalahan seperti itu tidak akan ditandai.

## Batasan

- **Tabel harus bergaris.** Lampiran tanpa garis kolom belum dikenali. Baris tanpa garis pemisah masih bisa.
- **Angka yang tidak ikut rumus mana pun tidak bisa dihitung ulang.** Pada pindaian, angka seperti itu dibaca dua kali dan
  digarisbawahi titik-titik. Salah baca yang sama dua kali tidak akan ketahuan, jadi cocokkan dengan mata.
- Tulisan tangan dan angka yang tertimpa stempel atau tanda tangan sering salah baca. Coretan centang bisa ikut terbaca sebagai isi
  sel.
- Halaman gambar teknik dan foto dilewati. Tabel kecil yang menempel di gambar teknik sering terbaca berantakan.
- Tabel yang terpotong ke samping menjadi beberapa halaman diperiksa sebagai tabel terpisah.
- "Dugaan penyebab" adalah petunjuk, bukan bukti. Konfirmasi ke pembuat BA dengan file Excel aslinya.

## Kerahasiaan

Dokumen hanya ada di memori selama aplikasi terbuka dan tidak pernah ditulis ke disk, kecuali laporan yang Anda unduh. Halamannya tidak
memuat apa pun dari internet dan hanya bisa dibuka dari komputer ini. Bila `OLLAMA_HOST` menunjuk ke komputer lain, gambar halaman
dikirim ke sana, dan aplikasi memperingatkannya.

## Pengembangan

```
./mvnw -f ba/pom.xml verify                                        # bangun ba/target/cek-ba.jar dan jalankan uji
./mvnw -f ba/pom.xml test -Dtest=SampleBaTest -Dtulis.contoh=true  # tulis ulang berkas contoh
```

Uji otomatis memakai Qwen tiruan (`FakeQwen`) yang mengenali potongan gambar, jadi alur baca ulang teruji tanpa model. Untuk mencoba
model sungguhan pada berkas contoh: `java -jar ba/target/cek-ba.jar periksa ba/src/main/resources/contoh/pindaian.pdf`.

Pustaka: Apache PDFBox, jbig2-imageio, jai-imageio-jpeg2000, Jackson, dan fastexcel.
