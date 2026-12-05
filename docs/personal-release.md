# BiliPai 定制版更新

Ubuntu 每周一 00:15 检查 `jay3-yy/BiliPai` 的正式 Release。发现新版本后，每天 00:30–06:00 的构建窗口处理候选版本。脚本从 `feature/agent-filter` 和最近通过验证的提交创建独立工作树，合并上游后运行 AI Agent 回归测试、R8 打包及 Android Lint。签名、应用 ID 和版本码通过校验后，安装包进入 `~/.local/state/bilipai-personal-release/ready/`。

合并冲突会保存工作树并暂停该候选版本。`status` 显示冲突位置。解决冲突后，在 `feature/agent-filter` 提交修复，再执行 `run --now`。测试和构建失败的日志保存在候选目录。

## 本机构建

先从已安装版本的 APK 记录签名和版本码。后续打包沿用 Ubuntu 上为该 APK 签名的密钥。

```bash
python3 scripts/personal_release.py init --reference-apk build/agent-optimized/BiliPai-0.11.6-optimized-agent-recall.apk
python3 scripts/personal_release.py check
python3 scripts/personal_release.py preview
python3 scripts/personal_release.py run --now
python3 scripts/personal_release.py install-timers
```

`preview` 试合并并检查必要的定制功能和测试文件。`run --now` 执行完整构建，可用于首次验证。`install-timers` 安装当前用户的 systemd 定时任务。锁屏、熄屏时任务照常运行。重启并登录 Ubuntu 后，定时器恢复，错过的构建在下一个夜间窗口进行。

```bash
python3 scripts/personal_release.py status
systemctl --user list-timers 'bilipai-personal-*'
journalctl --user -u bilipai-personal-nightly.service -n 50
```

## 发布到个人仓库

用有权写入 `yyangfly/BiliPai` 的 GitHub 账号在终端完成 `gh auth login --hostname github.com --web`。授权发布后，`publish` 上传已验证的包和校验文件。`install-timers --publish` 启用后续自动发布。发布的源码在 `personal-releases` 分支，手机读取形如 `personal-643` 的 Release。

```bash
python3 scripts/personal_release.py publish
python3 scripts/personal_release.py install-timers --publish
```

## 手机上更新

首次手动覆盖安装支持定制更新的 APK，然后打开 **设置 → 帮助与关于 → 更新**。可以手动检查，也可打开自动检查并授予通知权限。手机联网后由 Android 调度检查，发现新版本时通知一次。点通知进入 App 下载，校验通过后由 Android 确认覆盖安装。手机使用移动数据或任何能访问 GitHub 的网络均可更新。
