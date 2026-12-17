---
name: mazestage-audio
description: 在 MazeStage 的 Kotlin/PICO 项目中制作、替换或调试双时空环境声、机关音效和脚步声时使用。涵盖 AI 音源记录、低底噪混音、SoundPool 接入和模拟器验证。
---

# MazeStage 音频

先阅读 `docs/audio-design-plan.md` 和 `art/audio/sources.json`。对照 `MazeAudioController.kt` 中的 MazeCue、`MazeSession.kt` 的事件及 `HomeStage.kt` 的增益确定改动范围。

1. 优先使用 AI 生成的无歌词素材。古代层选择温和的石材、陶器和青铜共鸣，未来层选择银白机械与蓝紫晶体短音，保持相近的声音密度。避免持续嘶声、轰鸣和抢占机关提示的旋律。
2. 在音源清单登记生成工具、模型、提示词、任务 ID、原文件 SHA-256、成品文件及适用条款。临时签名下载地址与凭据仅供本地获取使用。
3. 将成品导出至 `app/src/main/res/raw/maze_*.ogg`，使用 24 kHz 单声道 Vorbis。按采样帧数 × 2 字节核算解码体积，单条控制在 1 MiB 以内。循环声检查首尾接缝，按轻档增益试听两轮，参考平均电平 −46 dBFS。对比机关提示和脚步的清晰度。
4. 按游戏事件触发短音效。用 `MazeSession` 处理事件时机，用 `MazeAudioController` 管理声道、交叉淡化和资源释放。让每个关键提示同时具有可见反馈。
5. 在项目根运行 `.\gradlew.bat testDebugUnitTest assembleDebug`。用模拟器的随机挑战检查切层、暂停、复位、静音、单独关闭环境声和离场。查看 MazeStage 日志中的 audio_ready、audio_mix 与 audio_play。真机试听时重点检查循环接缝、持续底噪和通关提示的音量。
