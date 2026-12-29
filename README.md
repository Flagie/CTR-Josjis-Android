# CTR Josjis

PS1 Crash Team Racing on your Android phone, modded by **Flagie**.

**[⬇ Get the latest APK](https://github.com/Flagie/CTR-Josjis-Android/releases/latest)** · `armeabi-v7a` · `arm64-v8a` · `x86`

## How to play

1. Install the APK (your phone needs OpenGL ES 3).
2. Open it and pick your own **NTSC-U** CTR disc image (BIN or CHD).
3. Hit **Play**.

The game itself isn't included, so bring your own copy.

## What's in it

### Display
- Menus in English or Indonesian
- 1x to 8x resolution (240p up to 1920p)
- 30, 60, 90, 120 FPS or uncapped
- 4:3, 16:9, 20:9, 21:9 or Auto
- Stretch to fill the screen
- FPS counter

### Graphics
- Normal or far draw distance
- Smooth geometry: Soft, Medium or Strong, near or far
- FXAA, CRT filter, dithering, upscaled 2D art

### Controls
- PS-style touch buttons you can move around, plus an analog skin
- Slide your thumb from X to O
- Gamepad support with button mapping and A/B ⇄ X/Y swap
- Vibration on button press and when you get hit

### Josjis Movement (experimental, off by default)
A simpler way to drive. Turn it on in **Settings > Controls**. Only works during races.

| Do this | How |
|---|---|
| Gas | Automatic |
| Steer | Hold the left or right side |
| Drift | Tap the other side |
| Boost 1, 2, 3 | Keep tapping, each one hits harder |
| Item (SKILL) | Touch the top |
| Brake | Touch the bottom |

- Steering: Sharp, Medium or Soft
- Tap: "Drift, then nos" or "Nos" right away

### Racing and characters
- Tweak speed, turning, jump and gravity
- Build your own P1: model, kart, icon, engine and stats

### Game and data
- Unlock all characters, gates and portals
- Skip the intro and hints
- Export and import your save
- Debug mode and logs for when something breaks

## For developers

- Android build guide: [README_ANDROID.md](README_ANDROID.md)
- About the CTR-DS fork: [README_CTRDS.md](README_CTRDS.md)

```
cd android
./gradlew assembleDebug
```

## Credits

| What | Who |
|---|---|
| CTR Josjis mod | [Flagie](https://github.com/Flagie) |
| Fork source (CTR Fusion) | [Ufoex/ctr-native-fusion](https://github.com/Ufoex/ctr-native-fusion) |
| First Android port | [Simon Butt (Simon358)](https://github.com/Simon358/ctr-native-android) |
| CTR Native | [CTR-tools/ctr-native](https://github.com/CTR-tools/ctr-native) |
| Decompilation | [CTR-ModSDK](https://github.com/CTR-tools/CTR-ModSDK) |
| PS1 compatibility | [PsyCross](https://github.com/OpenDriver2/PsyCross), [PSn00bSDK](https://github.com/Lameguy64/PSn00bSDK) |
| Multimedia | [SDL3](https://github.com/libsdl-org/SDL) |
| CHD reading | [libchdr](https://github.com/rtissera/libchdr) |

Third-party license details: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md)

---

Fan-made and unofficial. Crash Team Racing belongs to Sony Computer Entertainment / Naughty Dog. Licensed under [GPL-3.0](LICENSE).
