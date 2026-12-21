# LEGO Batman PSP Launcher (Android ARM64)

Launcher game PSP berbasis **Jetpack Compose + Material 3 + Libretro (`PPSSPP`)** yang dioptimalkan untuk **Advan X1 (MediaTek Helio G100 / Mali-G57)**.

## Fitur Lengkap
- **Manajer Game PSP** — Impor file `.iso`, `.cso`, `.pbp`, atau `.chd` menggunakan Android Storage Access Framework (tanpa izin penyimpanan luas), lengkap dengan indikator progres, pencarian, badge format/ukuran, waktu main terakhir, dan konfirmasi hapus.
- **Pengaturan Grafik Helio G100 / Mali-G57** — Preset cepat (Hemat Baterai 1x, Rekomendasi Seimbang 2x HD, Tajam 3x FHD), rasio layar (`16:9 PSP`, `4:3`, `Full`), frameskip (`Off`, `1`, `2`, `Auto`), mode rendering, filter tekstur bilinear/nearest, Hardware Transform, Vertex Cache, Fast Memory, dan opsi FPS overlay.
- **Custom Driver Manager** — Deteksi otomatis info perangkat, ABI (`arm64-v8a`), dan versi OpenGL ES; impor/kelola driver `.zip`/`.adpkg` beserta peringatan kompatibilitas Mali-G57.
- **Bluetooth Gamepad & Virtual Controls** — Deteksi real-time controller Bluetooth/USB HID (`InputManager`), **Live Gamepad Tester** interaktif, kontrol sentuh PSP multi-touch dengan analog stick dinamis, pengaturan ukuran/opasitas tombol, dan umpan balik getaran (haptic).
- **Layar Emulasi Fullscreen (`EmulationActivity`)** — Mode immersive landscape, `Save State` / `Load State`, `Reset Game`, Pause/Resume, FPS counter, toggle tombol sentuh, dan layar diagnostik aman jika core native belum dirakit.

## Cara Build APK Otomatis via GitHub Actions (Tanpa PC)
1. Push repository ini ke GitHub (`main` atau `master`).
2. Buka tab **Actions** → workflow **Build LEGO Batman PSP Launcher APK (ARM64)** berjalan otomatis (atau klik **Run workflow**).
3. Workflow akan mengunduh:
   - `libppsspp_libretro.so` (`arm64-v8a`) ke `app/src/main/jniLibs/arm64-v8a/`
   - `PPSSPP.zip` system assets ke `app/src/main/assets/system/PPSSPP/`
4. Gradle membangun `libretrobridge.so` (C++ OpenGL ES 3 + dynamic AAudio) dengan `ENABLE_NATIVE_BUILD=true` dan menghasilkan APK ARM64.
5. Unduh artifact **LegoBatman-PSP-Launcher-arm64** (`app-debug.apk`) dan pasang di HP Android Anda.

## Menjalankan Game
1. Buka aplikasi → tab **Game** → tekan **Tambah File Game PSP (.iso / .cso)**.
2. Pilih file game PSP yang Anda miliki secara legal dari penyimpanan HP.
3. Tekan **MAIN**.
