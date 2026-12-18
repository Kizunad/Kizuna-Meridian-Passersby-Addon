# 仓库协作约定

- 本仓负责 Minecraft Java 版 26.2 里从玩家身边路过的人：多久来一拨、来的是谁、走哪条路、和玩家之间发生什么。沿路走动归生人（`HumanoidTravels`），路归铺路（`RoadLines`），品德账、人情、选项按钮归剧情（`StoryEncounters`），皮肤归剧情（`StorySkins`）。
- 抽签、间隔、分值写成 `rules/` 里的纯函数，带单测；每种人的戏写在 `scene/`。
- 每个动作都用这个人自己的剪辑，不借别的剪辑凑数。
- Meridian 各附属按完整装配运行；不添加缺少必需附属时的替代路径。
- 台词交 Gemini 4 起草，界面文字自己写；台词里不出现数字和机制词。
- 简体中文沟通、文档与函数内意图注释；公开标识符用英文。文档唯一编辑源为 `docs/wiki/`。
- 未获授权不提交、推送或远端建仓。许可为 PolyForm Noncommercial 1.0.0。
- 构建、测试一律走 `~/Code/Kizuna-remote-session/scripts/kz`，不直接运行 `./gradlew`。
