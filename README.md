# Crash Team Racing - Mod by Flagie

Modifikasi port Android **Crash Team Racing** (PS1, 1999).

**[⬇ Download APK terbaru](https://github.com/Flagie/ctr-native-fusion/releases/latest)** — Android `armeabi-v7a`, `arm64-v8a`, `x86`

## Perubahan di mod ini

- Launcher baru, bahasa English / Indonesia
- Posisi tombol sentuh bisa diatur, dengan skin analog
- Pilihan rasio layar: 4:3, 16:9, 20:9, 21:9, Auto
- Getaran tombol dan getaran saat kena
- Penghitung FPS
- Export / import save
- Mode debug grafis (bawaan mati)

## Cara pakai

1. Pasang APK. Butuh perangkat dengan OpenGL ES 3.
2. Buka aplikasi, lalu pilih disc image CTR **NTSC-U** milik sendiri (BIN atau CHD).
3. Tekan **Main**.

Disc image game **tidak disertakan**.

## Untuk developer

- Panduan build Android: [README_ANDROID.md](README_ANDROID.md)
- Perubahan fork CTR-DS (layar kedua, FPS di atas 30, resolusi sampai 8x): [README_CTRDS.md](README_CTRDS.md)

```
cd android
./gradlew assembleDebug
```

## Kredit

- Sumber fork ini: [Ufoex/ctr-native-fusion](https://github.com/Ufoex/ctr-native-fusion)
- Port Android awal: [Simon Butt](https://github.com/Simon358)
- Dekompilasi: [CTR-ModSDK](https://github.com/CTR-tools/CTR-ModSDK)
- Lapisan kompatibilitas PS1: [PsyCross](https://github.com/OpenDriver2/PsyCross)
- Multimedia: [SDL3](https://github.com/libsdl-org/SDL)

Crash Team Racing adalah merek dagang Sony Computer Entertainment / Naughty Dog. Proyek ini tidak resmi.

Lisensi: [GPL-3.0](LICENSE)
