# LEGO Batman PSP Launcher (Universal Android: ARM64 + ARMv7)

Launcher game PSP ringan berbasis **Jetpack Compose + Material 3 + Libretro (`PPSSPP`)** yang otomatis menyesuaikan performa untuk **semua kelas perangkat**:
- **Di bawah Advan X1 (LOW — Entry-level / 32-bit / RAM ≤ 4 GB):** 1x PSP, Auto Frameskip, Skip Effects, FBO hemat RAM (`960×544`), fallback OpenGL ES 2.0.
- **Setara Advan X1 (MID — Helio G100 / Mali-G57):** 2x HD (`960×544`), Buffered Rendering, Hardware Transform, Vertex Cache, Fast Memory.
- **Di atas Advan X1 (HIGH — Flagship Snapdragon / Dimensity):** 3x FHD (`1440×816`), tekstur halus, framebuffer penuh (`1920×1088`), dukungan 16 KB page-size (Android 15/16).

## Fitur Utama
- **Deteksi Otomatis Perangkat** — Membaca RAM, CPU core, ABI (32/64-bit), SoC, dan versi OpenGL ES + tombol **Auto-Optimalkan Sesuai HP Ini**.
- **Manajer Game PSP** — Impor `.iso`, `.cso`, `.pbp`, `.chd` aman lewat SAF (tanpa izin penyimpanan luas), progres salin, pencarian, dan badge save state.
- **Custom Driver Manager** — Info hardware & peringatan kompatibilitas GPU Mali-G57 vs Snapdragon Turnip.
- **Bluetooth Gamepad & Kontrol Sentuh Multi-touch** — Deteksi real-time, Live Gamepad Tester, slider transparansi & ukuran tombol, dan haptic feedback.
- **Build Ringan** — Dependency berat yang tidak terpakai (Firebase, Room, Retrofit, Moshi) dinonaktifkan, aset gambar dikompresi ~10× lebih kecil, dan APK dipecah per arsitektur (per-ABI splits).

## Hasil Build GitHub Actions (Pilih Sesuai HP)
Workflow **Build LEGO Batman PSP Launcher APK** berjalan otomatis saat push ke `main`/`master` dan menghasilkan 3 artifact:
1. **`LegoBatman-PSP-arm64-v8a`** — Paling ringan untuk Advan X1 dan HP modern 64-bit.
2. **`LegoBatman-PSP-armeabi-v7a`** — Paling ringan untuk HP lama / 32-bit.
3. **`LegoBatman-PSP-Universal`** — Fallback untuk semua perangkat jika ragu memilih ABI.
