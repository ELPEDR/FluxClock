<div align="center">

# FluxClock

### A dynamic clock experience inspired by OPPO ColorOS 17.

An Android project focused on recreating the distinctive dynamic clock aesthetics of ColorOS, bringing its typography, proportions, and visual style into a customizable experience.

<br>

<img src="screenshots/Screenshot_FluxClock.jpg" width="50%" alt="FluxClock Main Interface">

<br>

[![GitHub](https://img.shields.io/badge/GitHub-Repository-black?logo=github)](https://github.com/ELPEDR/FluxClock)
![Platform](https://img.shields.io/badge/Platform-Android-green?logo=android)
![Status](https://img.shields.io/badge/Status-Development-orange)

</div>

---

## 📸 Screenshots

<div align="center">

### Main Interface
<img src="screenshots/Screenshot_FluxClock.jpg" width="50%" alt="FluxClock Interface">

### Home Screen
<img src="screenshots/Screenshot_Home.jpg" width="50%" alt="FluxClock Home Screen">

### Lock Screen
<img src="screenshots/Screenshot_LockScreen.jpg" width="50%" alt="FluxClock Lock Screen">

</div>

---

## ✨ About

FluxClock is an experimental Android project inspired by the dynamic clock and wallpaper experience found in OPPO ColorOS 17.

The main goal is to recreate the characteristic clock appearance, including its typography, adaptive proportions, and visual transitions.

The project explores how these visual elements can be reproduced outside the original ColorOS environment.

---

## 🎨 Design & Assets

FluxClock uses several third-party resources as part of its visual identity.

**Font**
- The OPPO Big Clock font originates from [OneUI-Lockscreen-Font-EXT](https://github.com/HeheJuice/OneUI-Lockscreen-Font-EXT).
- Additional text elements use Inter where the OPPO font lacks the required glyphs.

**Wallpapers**
- Wallpapers are sourced from OPPO ColorOS wallpapers.

**Icons**
- The icons shown in some screenshots come from the paid [iLiquidos icon pack](https://play.google.com/store/apps/details?id=com.eatos.iliquidos).
- This icon pack is **NOT included** in FluxClock and must be obtained separately.

---

## 🤖 AI-Assisted Development

AI tools played an important role throughout the development process, helping with implementation, experimentation, debugging, and interface refinement.

Tools used:
- ChatGPT
- Google AI Studio
- Gemini
- Claude

The project combines AI-assisted development with manual testing, adjustments, and experimentation.

---

## 🛠️ Building

### Requirements
- Android Studio
- Android SDK
- Gradle

### Setup

1. Clone the repository:

   ```bash
   git clone https://github.com/ELPEDR/FluxClock.git
   ```

2. Open the project in Android Studio.

3. Allow Gradle to synchronize the project.

4. Build and run the application on an Android device or emulator.

---

## ⚠️ Known Issues

- **Android 13 and below:** The application may crash on devices running Android 13 or older. The cause is currently under investigation.
- **Compatibility:** Android 14 or newer is recommended for the best experience.

These issues are known and will be investigated in future updates.

---

## ⚠️ Disclaimer

FluxClock is an independent, unofficial project.

It is not affiliated with, endorsed by, or associated with OPPO.

ColorOS, OPPO, and their respective assets and trademarks belong to their respective owners.

Third-party assets remain the property of their original creators and are subject to their respective licenses and terms.

---

## 📄 License

The source code license applies to the original code of this project only.

Third-party assets, including fonts, wallpapers, and icon packs, are not automatically covered by the project's license.

---

<div align="center">

**Made with curiosity, experimentation, and a lot of debugging.**

[ELPEDR / FluxClock](https://github.com/ELPEDR/FluxClock)

</div>

### Depth Estimation
FluxClock uses **Depth Anything V2 Small** for depth estimation, enabling depth-aware visual effects.

- Model: [Depth Anything V2](https://github.com/DepthAnything/Depth-Anything-V2)
- Variant: Small