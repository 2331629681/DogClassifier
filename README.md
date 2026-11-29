<div align="center">

# DogClassifier

**Android on-device inference application (Java + PyTorch Mobile Lite) for real-time few-shot dog breed classification without cloud dependencies.**

<p>
  <a href="README_ZH.md">简体中文</a> ·
  <a href="https://github.com/Daemon0228/FSL_Dog_Project">Training & Export Repo (FSL_Dog_Project)</a>
</p>

<p>
  <img src="https://img.shields.io/badge/Platform-Android_(Java)-16a34a?style=flat-square" alt="Android Java" />
  <img src="https://img.shields.io/badge/Inference-PyTorch_Mobile_Lite-ee4c2c?style=flat-square" alt="PyTorch Mobile" />
  <img src="https://img.shields.io/badge/Build-Gradle_Kotlin_DSL-2563eb?style=flat-square" alt="Gradle" />
  <img src="https://img.shields.io/badge/License-MIT-475569?style=flat-square" alt="MIT License" />
</p>

</div>

---

## Overview

**DogClassifier** is the mobile deployment half of [**FSL_Dog_Project**](https://github.com/Daemon0228/FSL_Dog_Project). It runs an exported MobileNetV3-Small Prototypical Network (`.ptl`) completely on-device inside Android, extracts a 576-dimensional embedding from a selected or captured photo, and matches it against bundled class prototypes in `app/src/main/assets/dog_memory.json`.

---

## On-Device Inference Flow

```mermaid
flowchart LR
    Img["Camera / Gallery Image"] --> Pre["Resize & Normalize Tensor"]
    Pre --> PTL["PyTorch Mobile Lite (.ptl)<br/>(MobileNetV3-Small Encoder)"]
    PTL --> Emb["576-d Feature Vector"]
    Emb --> Match["Euclidean Distance Matching<br/>against assets/dog_memory.json"]
    Match --> UI["Predicted Breed & Confidence UI<br/>(MainActivity.java)"]
```

## Build & Run

Open the repository root in **Android Studio**, sync Gradle (`build.gradle.kts`), and run on an Android device or emulator. Model weights and `dog_memory.json` live under `app/src/main/assets/`.

## License

Released under the [MIT License](LICENSE).
