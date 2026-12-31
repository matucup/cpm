# CPM: evaluasi jadwal DCMA 14 dan critical path sebenarnya

Aplikasi ini membaca file Microsoft Project (`.mpp`), lalu:

1. **Menilai** jadwal dengan 14 metrik DCMA.
2. **Memberi saran** untuk setiap task yang bermasalah, termasuk kandidat predecessor atau successor yang hilang.
3. **Menelusuri critical path sebenarnya**, yaitu rangkaian pekerjaan yang benar-benar menentukan tanggal selesai.

![Ringkasan hasil evaluasi](docs/ringkasan.png)

> **Aplikasi kedua di repositori ini:** [Cek BA](ba) membaca lampiran progres berita acara (termasuk hasil pindai, dengan Qwen
> lokal) dan memeriksa apakah hitungannya benar.

## Mengapa critical path-nya bisa berbeda dari MS Project

MS Project menandai sebuah task kritis bila Total Slack-nya nol. Slack itu ikut berubah karena deadline, constraint,
As Late As Possible, dan kalender, sehingga warna merah belum tentu berarti menentukan akhir proyek.

Aplikasi ini menelusuri mundur dari akhir proyek lewat link yang benar-benar menahan tanggal. Tanggal yang dipaksakan
(hard constraint dan task manual) dilunakkan lebih dulu, supaya keterlambatan yang tertutup olehnya kelihatan.

![Critical path sebenarnya](docs/critical-path.png)

Pada jadwal contoh di atas, file menampilkan serah terima 19 Februari 2027. Satu Must Start On di *Komisioning sistem*
menutupi keterlambatan 53 hari kerja: menurut logikanya, serah terima baru 5 Mei 2027. Metrik *Hard Constraints* dan
*CPLI* tetap lulus di jadwal itu, jadi **skor DCMA saja tidak cukup**.

## Cara memakai

| Cara | Cocok untuk | Yang dibutuhkan |
|---|---|---|
| **GitHub Codespaces** | Mencoba tanpa memasang apa pun | Akun GitHub |
| **Windows** | Pemakaian sehari-hari, jadwal rahasia | Tidak ada; Java sudah disertakan |
| **File JAR** | macOS, Linux, server | Java 17 atau lebih baru |
| **Otomatis di GitHub** | Mengevaluasi setiap kali jadwal diunggah | **Repositori privat** |

**Codespaces.** Klik **Code > Codespaces > Create codespace**. Aplikasi terbuka sendiri di browser; penyiapan
pertama butuh beberapa menit. File yang diunggah ke sana tidak masuk ke repositori.

**Windows.** Buka tab **Actions**, pilih *CI* yang terakhir berhasil, unduh artifact `cpm-windows`, ekstrak, lalu jalankan
`CPM.exe`. Windows mungkin memperingatkan karena aplikasi ini tidak ditandatangani; pilih *More info > Run anyway*. GitHub
menghapus artifact setelah 90 hari; buat rilis (lihat [Pengembangan](#pengembangan)) supaya unduhannya tetap ada.

**File JAR.** Unduh artifact `cpm-jar` dari tempat yang sama:

```
java -jar cpm.jar                      # antarmuka web
java -jar cpm.jar evaluasi jadwal.mpp  # tulis laporan HTML, Excel, Markdown, dan JSON
java -jar cpm.jar --help
```

**Otomatis di GitHub.** Unggah `.mpp` ke folder [`jadwal`](jadwal). Hasilnya muncul di tab **Actions**. Workflow ini menolak
bekerja selama repositori publik, karena isi folder itu bisa dilihat siapa saja.

### Kerahasiaan

File diproses di memori dan tidak disimpan. Halamannya tidak memuat apa pun dari internet, dan secara bawaan hanya bisa
dibuka dari komputer yang menjalankannya.

## 14 metrik

Yang dihitung adalah task aktif yang belum selesai, tanpa summary, milestone, dan Level of Effort (LOE). LOE dikenali dari
kata "LOE", "Level of Effort", atau "Hammock" di nama task, atau dari kolom Text yang berisi "LOE".

| # | Metrik | Lulus bila | Catatan |
|---:|---|---|---|
| 1 | Logic | ≤ 5% task tanpa predecessor atau successor | Satu task awal dan satu titik selesai dikecualikan |
| 2 | Leads | 0% link dengan lag negatif | |
| 3 | Lags | ≤ 5% link dengan lag positif | |
| 4 | Relationship Types | ≥ 90% link bertipe FS | |
| 5 | Hard Constraints | ≤ 5% task dengan MSO, MFO, SNLT, atau FNLT | |
| 6 | High Float | ≤ 5% task dengan total float > 44 hari kerja | Float task berkalender lain dikonversi ke hari kerja proyek |
| 7 | Negative Float | 0% task dengan float < 0 | Akar penyebabnya (deadline atau constraint) ikut dilacak |
| 8 | High Duration | ≤ 5% task berdurasi > 44 hari kerja | Durasi baseline; bila tidak ada, durasi saat ini |
| 9 | Invalid Dates | 0% tanggal rencana sebelum, atau realisasi sesudah, status date | Dibandingkan per hari |
| 10 | Resources | 0% task tanpa resource atau biaya | Tidak dinilai bila jadwal memang tanpa resource |
| 11 | Missed Tasks | ≤ 5% task jatuh tempo yang meleset dari baseline | Termasuk yang sudah selesai tetapi terlambat |
| 12 | Critical Path Test | Akhir proyek bergeser sebanding saat task kritis diperpanjang 600 hari | Titik berhentinya penundaan ditunjukkan |
| 13 | CPLI | ≥ 0,95 | (sisa panjang critical path + float terhadap baseline) / sisa panjang |
| 14 | BEI | ≥ 0,95 | Task selesai / task yang seharusnya selesai |

Definisinya mengikuti DCMA-EA PAM 200.1. Dokumen aslinya menolak diunduh secara otomatis, jadi rumus di sini dicocokkan
dengan dua sumber yang mengutipnya: [e-book Ten Six Consulting](https://tensix.com/wp-content/uploads/2025/02/Ten-Six-An-Introduction-to-the-DCMA-14-Point-Assessment-Guidelines-eBook.pdf)
dan [dokumentasi Deltek Acumen](https://help.deltek.com/Product/Acumen/8.11/GA/DCMA%2014%20Point%20Assessment%20Metric%20Descriptions.html).
Bila perusahaan Anda punya pedoman sendiri, bandingkan dulu populasi dan ambangnya.

## Seberapa akurat

Setiap perubahan kode diuji terhadap 717 file `.mpp` yang disimpan MS Project 98 sampai 2019:

- **Tanggal mulai**: dihitung ulang dari predecessor untuk 1.154 task, semuanya sama dengan MS Project.
- **Total slack**: sama untuk 1.252 dari 1.262 task. Selisihnya berasal dari file dengan kalender campuran atau progres
  yang tidak konsisten.
- **Simulasi penundaan**: 6.255 tanggal, semuanya sama dengan penjadwal milik MPXJ, implementasi yang terpisah.

Kebanyakan file uji itu kecil (paling besar 126 task) dan jarang memuat progres. **Pada jadwal besar yang sedang berjalan,
periksa beberapa hasilnya di MS Project** sebelum dipakai untuk keputusan atau klaim.

## Batasan

- **Kandidat link hanyalah usulan** dari kedekatan waktu dan WBS. Aplikasi tidak tahu urutan kerja di lapangan.
- File `.mpp` tidak bisa ditulis balik. Perbaikannya dikerjakan di MS Project, dengan daftar di Excel sebagai panduan.
- Bila status date kosong, dipakai tanggal file terakhir disimpan. Hal ini selalu diberitahukan dan bisa diganti.
- Subproyek yang disisipkan dianggap satu task bertanggal tetap, karena isinya ada di file lain.
- Jadwal yang dihitung mundur dari tanggal selesai belum didukung penuh; aplikasi memberi peringatan.

## Pengembangan

```
./mvnw verify                          # bangun target/cpm.jar dan jalankan uji
scripts/ambil-korpus.sh korpus         # ambil file .mpp asli untuk uji akurasi
MPP_CORPUS=korpus ./mvnw verify        # termasuk uji akurasi
```

Untuk menerbitkan rilis, buat tag `v1.0.0`; CI akan melampirkan JAR dan paket Windows.

File `.mpp` dibaca dengan [MPXJ](https://www.mpxj.org) (LGPL 2.1). Pustaka lain: Jackson, Apache POI, fastexcel, dan JAXB.
