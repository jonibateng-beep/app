# DroidForge APK Compiler (On-Device Android Studio & Web-to-APK Builder)

Compiler APK native mandiri yang berjalan **100% offline di HP Android** (tanpa Termux, tanpa PC, tanpa internet saat kompilasi), mendukung:
- **Web / HTML5 App** (single `index.html` maupun ZIP lengkap berisi JS, CSS, gambar, audio, font)
- **Java Native App** (single/multi-file `.java`, `res/`, `assets/`, `libs/*.jar`, `jniLibs/`)
- **Kotlin Native App** (single/multi-file `.kt` + `.java`, `res/`, `assets/`, `libs/*.jar`, `jniLibs/`)

## Cara Compile Otomatis di GitHub Actions
1. Buat repository baru di GitHub (Public atau Private).
2. Ekstrak seluruh isi ZIP ini lalu upload ke root repository (pastikan folder `.github/workflows/build-apk.yml` ikut ter-upload).
3. Buka tab **Actions** pada repository GitHub Anda, pilih workflow **Build DroidForge APK Compiler**, lalu klik **Run workflow**.
4. Setelah proses selesai (~3-5 menit), unduh file **`DroidForge-APK-Compiler.apk`** pada bagian **Artifacts** di halaman workflow tersebut.
