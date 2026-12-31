# Memasang Cek BA di laptop Windows

Sekitar 30 menit dengan internet 30 Mbps, sebagian besar menunggu unduhan. Internet hanya dibutuhkan saat memasang; setelah itu
semuanya berjalan di laptop Anda sendiri.

## Yang dibutuhkan

| | Hanya PDF digital | PDF hasil pindai juga |
|---|---|---|
| Langkah yang dikerjakan | 1 | 1, 2, dan 3 |
| Windows | 10 atau 11, 64-bit | 10 versi 22H2 ke atas, atau 11 |
| Unduhan | 35 MB | sekitar 5 GB |
| Ruang disk kosong | 200 MB | 10 GB |
| Memori | 4 GB | 16 GB, atau 8 GB dengan aplikasi lain ditutup |

Saat membaca hasil pindai, terpakai sekitar 4 GB memori. Tidak butuh hak administrator, Java, atau akun apa pun selain GitHub untuk
mengunduh.

## Langkah 1: buka Cek BA

1. Masuk ke GitHub, buka [daftar build Cek BA](https://github.com/matucup/cpm/actions/workflows/ba.yml), lalu klik baris teratas yang
   bercentang hijau. Gulir ke bagian **Artifacts** dan klik **cek-ba-windows**.
2. Klik kanan file zip yang terunduh, pilih **Properties**, centang **Unblock** di bagian bawah bila ada, lalu **OK**.
3. Klik kanan lagi, pilih **Extract All…**, dan ekstrak ke folder yang mudah dicari, misalnya `Documents`. Jangan menjalankannya
   langsung dari dalam zip.
4. Buka folder hasil ekstraknya, masuk ke `CekBA`, lalu klik dua kali **CekBA** (jenisnya *Application*).
5. Bila Windows menampilkan *Windows protected your PC*, klik **More info**, lalu **Run anyway**. Peringatan itu muncul karena aplikasinya
   tidak memakai sertifikat berbayar.

Sebuah jendela hitam terbuka, lalu halaman Cek BA muncul di browser. **Biarkan jendela hitam itu terbuka** selama aplikasi dipakai,
karena itulah mesinnya; boleh dikecilkan.

![Layar awal sebelum Ollama dipasang](pasang/sebelum-ollama.png)

Coba klik contoh **PDF digital**. Hasilnya muncul dalam beberapa detik. Bila BA Anda selalu PDF digital, pemasangannya sudah selesai.

## Langkah 2: pasang Ollama

Ollama adalah program gratis yang menjalankan Qwen di laptop.

1. Klik tautan **ollama.com/download** di halaman Cek BA, lalu unduh versi Windows (2,1 GB).
2. Jalankan `OllamaSetup.exe`, klik **Install**, dan tunggu beberapa menit.
3. Jendela *Welcome to Ollama!* akan muncul. **Tutup saja**, tidak perlu mendaftar. Ollama tetap berjalan di latar belakang.
4. Kembali ke halaman Cek BA. Dalam beberapa detik statusnya berubah sendiri menjadi *Tinggal mengunduh Qwen*.

![Jendela sambutan Ollama yang boleh ditutup](pasang/sambutan-ollama.png)

## Langkah 3: unduh Qwen

1. Biarkan pilihan `qwen3.5:2b`, lalu klik **Unduh Qwen** (2,7 GB).
2. Tunggu sampai tertulis *Qwen siap membaca hasil pindai*.

![Memilih dan mengunduh Qwen](pasang/unduh-qwen.png)

## Pastikan berhasil

Klik contoh **hasil pindai**. Dalam satu sampai beberapa menit harus muncul **1 angka perlu diperbaiki**, dengan nilai tertulis 78,9385 dan
seharusnya 77,9385. Bila itu yang muncul, semuanya sudah benar terpasang.

![Hasil contoh pindaian](pasang/hasil.png)

## Pemakaian sehari-hari

- Klik dua kali `CekBA.exe`, lalu **Pilih berita acara**. Supaya mudah, klik kanan `CekBA.exe` dan pilih **Send to › Desktop**.
- Untuk hasil pindai, isi kotak **Halaman** dengan halaman lampirannya saja, misalnya `3-4`. Waktunya sebanding dengan jumlah sel:
  satu rekap 70 baris sekitar 9 menit tanpa kartu grafis.
- **Unduh Excel** atau **Unduh laporan** untuk menyimpan hasil. Setelah aplikasi ditutup, hasil yang tidak diunduh hilang.
- Selesai memakai: tutup jendela hitamnya.

## Bila ada masalah

| Yang terjadi | Yang dilakukan |
|---|---|
| Browser tidak terbuka sendiri | Ketik alamat yang tertulis di jendela hitam, biasanya `http://localhost:8090` |
| Tetap tertulis *Qwen belum siap* setelah Ollama dipasang | Ollama belum berjalan. Buka **Ollama** dari menu Start |
| *Smart App Control* memblokir aplikasi, tanpa tombol *Run anyway* | Windows 11 ini tidak mengizinkan aplikasi tanpa sertifikat, dan tidak ada pengecualian per aplikasi. Jalan keluarnya versi Java: pasang [Java](https://adoptium.net), unduh `cek-ba-jar` dari tempat yang sama, lalu jalankan `java -jar cek-ba.jar` di Command Prompt |
| Laptop kantor menolak memasang program | Minta bagian TI mengizinkan `CekBA.exe` dan Ollama, atau pakai laptop lain |
| Unduhan Qwen gagal di tengah jalan | Klik **Unduh Qwen** lagi; unduhannya dilanjutkan |
| Drive C hampir penuh | Pindahkan tempat model lewat variabel `OLLAMA_MODELS`, sesuai [petunjuk Ollama](https://docs.ollama.com/windows) |
| Membaca pindaian sangat lambat | Colokkan charger, tutup aplikasi lain, dan batasi halamannya |

## Memperbarui dan menghapus

- **Memperbarui**: unduh paket terbaru, lalu timpa folder `CekBA` yang lama. Ollama dan Qwen tidak perlu dipasang ulang.
- **Menghapus**: hapus folder `CekBA`, lalu copot Ollama lewat **Settings › Apps**.
