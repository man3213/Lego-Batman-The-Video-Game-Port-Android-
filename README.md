# Lego Batman The Video Game (Android Port: ARM64 + ARMv7)

Port khusus **Lego Batman The Video Game (PSP)** berbasis **Jetpack Compose + Material 3 + Libretro (`PPSSPP`)** yang otomatis menyesuaikan performa untuk **semua kelas perangkat**:
- **Di bawah Advan X1 (LOW — Entry-level / 32-bit / RAM ≤ 4 GB):** 1x PSP, Auto Frameskip, Skip Effects, Lazy Textures, Software Skinning, dan fallback OpenGL ES 2.0.
- **Setara Advan X1 (MID — Helio G100 / Mali-G57):** 1x PSP Buffered lancar (opsi 2x HD tersedia), Auto Frameskip, Lazy Textures, Matikan Efek Berat, dan pembacaan ISO cepat bebas FUSE.
- **Di atas Advan X1 (HIGH — Flagship Snapdragon / Dimensity):** 2x–3x HD, Cache ISO di RAM, tekstur halus, dan dukungan 16 KB page-size (Android 15/16).

## Fitur Utama
- **Kunci Khusus LEGO Batman** — Memvalidasi header asli `UMD_DATA.BIN` / `PARAM.SFO` di file `.iso`, `.cso`, maupun `.pbp` (`ULUS-10380` / `ULES-01151`) dan otomatis memblokir game lain.
- **Audio Low-Latency Bebas Gremesek** — Callback *ring buffer* AAudio dengan *catch-up crossfade* halus agar suara responsif dan tidak pecah.
- **Kontrol Sentuh Bergaya PPSSPP** — Transparan *frosted*, D-Pad silang 8 arah geser, trigger `L`/`R` melengkung, dan posisi lebih ke tengah agar nyaman di ibu jari.
- **Bluetooth Gamepad & Custom Driver** — Deteksi controller real-time, Live Gamepad Tester, slider transparansi/ukuran, dan info kompatibilitas GPU.

## Hasil Build GitHub Actions (Pilih Sesuai HP)
Workflow **Build Lego Batman The Video Game APK** berjalan otomatis saat push ke `main`/`master` dan menghasilkan 3 artifact:
1. **`Lego Batman The Video Game (arm64-v8a)`** — Paling ringan untuk Advan X1 dan HP modern 64-bit.
2. **`Lego Batman The Video Game (armeabi-v7a)`** — Paling ringan untuk HP lama / 32-bit.
3. **`Lego Batman The Video Game (Universal)`** — Fallback untuk semua perangkat jika ragu memilih ABI.
