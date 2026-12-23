# Google Play Store Listing & Submission Package

---

## 1. Store Metadata

### **App Name (Title)**
`FROG Studio`

### **Short Description** (Max 80 chars)
`Ultrafast laser pulse measurement, simulation & PCGP phase retrieval.`

### **Full Description** (Max 4,000 chars)
```text
FROG Studio is an advanced ultrafast optical pulse measurement, simulation, and phase retrieval suite designed for laser physicists, optical engineers, and ultrafast science laboratories.

Key Features:

🔬 HARDWARE SCAN & ACQUISITION
• Direct USB connectivity to Ocean Optics USB2000+ spectrometers via Android USB Host endpoints, with automatic EEPROM calibration coefficient parsing.
• Sub-micron linear delay stage control via SmarAct MCS USB-to-UART controllers (115200 8N1).
• Automated multi-step 2D FROG trace acquisition with ongoing foreground service protection and WakeLock stability.
• Live spectrum streaming and single-shot background subtraction with parameter mismatch detection.

⚡ SIMULATION & MATERIAL DISPERSION
• Fast 2D FROG trace synthesis across 64×64, 128×128, and 256×256 FFT grid sizes.
• Full spectral phase modeling including GDD (fs²), TOD (fs³), and FOD (fs⁴).
• Built-in Sellmeier material dispersion curves for N-BK7, Fused Silica, SF10, SF11, Sapphire, CaF₂, MgF₂, and LiF.
• Supports SHG-FROG, PG-FROG, SD-FROG, TPA-FROG, and X-FROG geometries.
• Selectable spectrogram colormaps: Jet (Rainbow), Viridis, Magma, Thermal, and Grayscale.

🎯 ULTRA-FAST PHASE RETRIEVAL ALGORITHMS
• High-Speed PCGP (Principal Component Generalized Projections) delivering quadratic convergence in 15–30 iterations.
• Generalized Projections (GP) running with FFT acceleration.
• SPSA / Adam stochastic optimization for complex loss landscapes.
• Center-of-mass drift correction eliminating delay and phase wandering.
• Real-time temporal pulse intensity I(t) and phase φ(t) curve overlays.
• Automatic fourth-order polynomial fitting for retrieved GDD, TOD, and FOD dispersion values.

📊 EXPORT & REPORTING
• 1-tap CSV export for measured FROG traces, simulated matrices, and retrieved pulse fields.
• Instant generation and sharing of 1-page PDF laboratory reports containing trace figures, retrieved pulse duration (FWHM), error history, and dispersion fits.
```

---

## 2. Categorization & Contact Info
- **Application Category**: Tools / Productivity / Science
- **Content Rating**: Everyone
- **Target Audience**: Researchers, engineers, students (18+)
- **Developer Email**: xinhua.xie@psi.ch

---

## 3. Required Graphic Assets
- **App Icon**: `play_store_assets/app_icon_512x512.png` (512×512 px PNG)
- **Feature Graphic**: `play_store_assets/feature_graphic_1024x500.png` (1024×500 px PNG)
- **Phone Screenshots**: 1080×1920 px screenshots showcasing Hardware, Simulation, Retrieval, and PDF Export.

---

## 4. Privacy Policy Summary
FROG Studio operates strictly on-device. It requires:
1. `android.hardware.usb.host`: To communicate directly with attached spectrometers and delay stages.
2. `WAKE_LOCK` & `FOREGROUND_SERVICE_CONNECTED_DEVICE`: To maintain uninterrupted USB hardware communication during automated multi-step FROG scans.
3. No user data, analytics, or personal information is collected, stored remotely, or transmitted to any external server.
