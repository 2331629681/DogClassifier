<div align="center">

# DogClassifier（Android 端侧小样本犬种识别应用）

**基于 Java 与 PyTorch Mobile Lite 的纯离线 Android 端侧推理应用，无需云端接口即可实时完成小样本犬种分类。**

<p>
  <a href="README.md">English</a> ·
  <a href="https://github.com/Daemon0228/FSL_Dog_Project">模型训练与导出仓库 (FSL_Dog_Project)</a>
</p>

<p>
  <img src="https://img.shields.io/badge/Platform-Android_(Java)-16a34a?style=flat-square" alt="Android Java" />
  <img src="https://img.shields.io/badge/Inference-PyTorch_Mobile_Lite-ee4c2c?style=flat-square" alt="PyTorch Mobile" />
  <img src="https://img.shields.io/badge/Build-Gradle_Kotlin_DSL-2563eb?style=flat-square" alt="Gradle" />
  <img src="https://img.shields.io/badge/License-MIT-475569?style=flat-square" alt="MIT License" />
</p>

</div>

---

## 项目简介

**DogClassifier** 是 [**FSL_Dog_Project**](https://github.com/Daemon0228/FSL_Dog_Project) 的移动端推理落地应用。应用在本地加载导出的 MobileNetV3-Small 原型网络（`.ptl`），将图片编码为 576 维特征向量并与 `app/src/main/assets/dog_memory.json` 中的类别原型中心做欧氏距离匹配，全程零云端依赖。

```mermaid
flowchart LR
    Img["拍照 / 相册图片"] --> Pre["预处理与张量归一化"]
    Pre --> PTL["PyTorch Mobile Lite (.ptl)<br/>(MobileNetV3-Small 特征提取)"]
    PTL --> Emb["576 维特征向量"]
    Emb --> Match["与 assets/dog_memory.json 做欧氏距离匹配"]
    Match --> UI["展示识别犬种与置信度<br/>(MainActivity.java)"]
```

## 构建运行

使用 **Android Studio** 打开仓库根目录，等待 Gradle 同步完成后即可直接编译运行到真机或模拟器。

## License

[MIT License](LICENSE)
