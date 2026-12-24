package ai.nolee.notetaker

import androidx.compose.runtime.*

/** Translate interface labels only. Identifiers, provider responses and stored notes stay intact. */
enum class UiLanguage(val tag:String, val nativeName:String) {
    ENGLISH("en","English"), CHINESE("zh-CN","简体中文");

    fun choose(english:String, chinese:String) = if(this==CHINESE) chinese else english
    fun label(key:String) = if(this==CHINESE) zh[key] ?: key else key

    fun queue(message:String):String {
        if(this==ENGLISH) return message
        val base=message.substringBefore("; retry ")
        val retry=message.substringAfter("; retry ","").substringBefore(" ")
        return label(base) + if(retry.isEmpty()) "" else "，已安排第 $retry 次重试"
    }

    fun face(status:String?):String? {
        if(this==ENGLISH || status==null) return status
        val key=status.trim().trimEnd('.','…').lowercase()
        return when(key) {
            "auto record is on" -> "自动录音已开启"
            "talk off · settings" -> "请在设置中开启对话"
            "no audio" -> "暂无语音回复"
            "mic permission","microphone permission" -> "请开启麦克风权限"
            "mic unavailable" -> "麦克风不可用"
            "listening" -> "正在聆听"
            "recording" -> "录音中"
            "saving" -> "保存中"
            "transcribing" -> "正在转写"
            "summarising" -> "正在生成摘要"
            "synthesising" -> "正在合成语音"
            "asking nolee ai" -> "正在询问 Nolee AI"
            "searching" -> "正在搜索"
            "answering" -> "正在回答"
            "processing" -> "正在处理"
            "organising" -> "正在整理"
            "syncing" -> "正在同步"
            "speaking" -> "正在播报"
            "follow-up · listening" -> "请继续说"
            "follow-up · recording" -> "正在听你说"
            "voice sample saved" -> "声纹样本已保存"
            "enrolling owner voice" -> "正在录入声纹"
            "playback ready" -> "可以播放"
            "playing retained audio" -> "正在播放录音"
            "offline · queued" -> "离线，已加入队列"
            "error · check logs" -> "出错了，请查看日志"
            else -> when {
                key.startsWith("owner voice restored") -> "已恢复本人声纹"
                key.startsWith("retained audio") -> "录音已不可用"
                key.startsWith("speak naturally") -> "请自然说话 8 秒"
                key.contains("allowance") -> "额度已用完"
                key.contains("root") || key.contains("activation") -> "请检查授权"
                else -> "请查看系统日志"
            }
        }
    }
}

val LocalLanguage = compositionLocalOf { UiLanguage.ENGLISH }

@Composable internal fun ui(key:String) = LocalLanguage.current.label(key)
@Composable internal fun ui(en:String, zh:String) = LocalLanguage.current.choose(en,zh)

private val zh = mapOf(
    "Settings" to "设置",
    "Language" to "语言",
    "LANGUAGE" to "语言",
    "INDEX" to "设置",
    "ROOT / NOTETAKER / " to "主页 / 录音笔 / ",
    "QUEUE" to "处理队列",
    "OWNER / VOICE" to "本人 / 声纹",
    "PEOPLE" to "说话人",
    "SYSTEM" to "系统",
    "COLORS" to "配色",
    "RECORDINGS" to "录音",
    "SYSTEM / RESET" to "系统 / 重置",
    "SYSTEM / ERRORS" to "系统 / 错误日志",
    "NOLEE AI / VOICE" to "Nolee AI / 音色",
    "Teach Nolee your voice" to "让 Nolee 认识你的声音",
    "This helps Nolee distinguish you from other speakers. You can skip and do it later in Settings." to "录入声纹后，Nolee 就能分辨你和其他人的声音。也可以先跳过，稍后在设置中录入。",
    "Your name" to "你的名字",
    "Name this device" to "设备名称",
    "Wrist, desk, spare…" to "腕上、桌面、备用…",
    "Read now…" to "请朗读…",
    "Record this sentence" to "录制这句话",
    "Skip for now" to "暂时跳过",
    "Recordings" to "录音",
    "Listen and read" to "回听录音，查看笔记",
    "Colors" to "配色",
    "CAPTURE BEHAVIOUR" to "录音设置",
    "Auto record" to "自动录音",
    "VOICE START · SILENCE STOP" to "说话时开始，静音后停止",
    "Hold to talk" to "按住说话",
    "USE NOLEE AI" to "使用 Nolee AI 对话",
    "Voice, web search and allowance" to "音色、联网搜索和用量",
    "FILESYSTEM" to "数据管理",
    "Processing queue" to "处理队列",
    "No recent jobs" to "暂无处理任务",
    "Owner voice" to "我的声纹",
    "Manage your voiceprint" to "管理本人的声纹",
    "People registry" to "说话人管理",
    "System" to "系统",
    "Services, logs and reset" to "服务、日志和重置",
    "Exit kiosk" to "退出锁定模式",
    "Return to Nolee Launcher" to "返回 Nolee 启动器",
    "Launcher declined exit" to "启动器未允许退出",
    "Nolee Launcher unavailable" to "Nolee 启动器不可用",
    "Unable to open Nolee Launcher" to "无法打开 Nolee 启动器",
    "SCREEN ROTATION" to "屏幕方向",
    "OPEN  ›" to "打开  ›",
    "VOICE" to "语音",
    "Spoken answers" to "语音回复",
    "TURN OFF FOR TEXT ONLY" to "关闭后仅显示文字",
    "Spoken voice" to "回复音色",
    "WEB" to "网络",
    "Web search" to "联网搜索",
    "CURRENT FACTS WHEN NEEDED" to "需要时查询最新信息",
    "On, Nolee AI may search the web for current facts. This uses the shared search allowance." to "开启后，Nolee AI 可联网查询最新信息，会消耗共享搜索额度。",
    "ALLOWANCE" to "剩余额度",
    "Checking Nolee AI…" to "正在查询 Nolee AI…",
    "Status" to "状态",
    "active" to "已激活",
    "not active" to "未激活",
    "expired" to "已过期",
    "attention" to "需检查",
    "This month" to "本月",
    "Today" to "今日",
    "Included until" to "有效期至",
    "Nolee AI is ready." to "Nolee AI 已就绪。",
    "Activate Nolee AI in Nolee Launcher → Applications." to "请在 Nolee 启动器的「应用」中激活 Nolee AI。",
    "The included Nolee AI year has expired." to "附赠的一年 Nolee AI 服务已到期。",
    "Nolee AI could not be checked." to "暂时无法查询 Nolee AI 状态。",
    "Activate and manage the key in Nolee Launcher → Applications → Nolee AI." to "请在 Nolee 启动器 → 应用 → Nolee AI 中激活和管理密钥。",
    "Allow Root access for Notetaker in Nolee Launcher → System → Access, and activate Nolee AI in Applications." to "请在 Nolee 启动器 → 系统 → 权限中授予录音笔 Root 权限，并在「应用」中激活 Nolee AI。",
    "Check activation and key status in Nolee Launcher → System → Applications → Nolee AI." to "请在 Nolee 启动器 → 系统 → 应用 → Nolee AI 中检查激活状态和密钥。",
    "Nolee AI search allowance reached. Turn web search off or wait for next month." to "本月搜索额度已用完，请关闭联网搜索或等到下月再试。",
    "Nolee AI allowance reached. Check usage in Settings → Nolee AI." to "Nolee AI 额度已用完，请在设置 → Nolee AI 中查看用量。",
    "Question counts. Daily and monthly limits both apply. Today resets at midnight UTC." to "按提问次数统计，每日和每月均有上限。每日额度在北京时间早上 8 点重置。",
    "SPOKEN VOICE" to "回复音色",
    "ON" to "已选",
    "Nolee AI uses this voice when spoken answers are on." to "开启语音回复后，Nolee AI 将使用此音色。",
    "No recordings have been queued yet." to "暂无待处理的录音。",
    "Teach Nolee your voice so it can separate you from other speakers." to "录入声纹，让 Nolee 区分你和其他说话人。",
    "Owner name" to "我的名字",
    "OPTIONAL REFRESH" to "可重新录入",
    "Refresh voiceprint" to "更新声纹",
    "Tencent capacity unavailable" to "暂时无法获取声纹容量",
    "Play 1–3 are separate clips Nolee currently believes are the same speaker. ‘This is me’ assigns that voice to the owner; Merge combines two non-owner entries." to "播放 1 至 3 段样本，确认是否为同一人。选择「这是我」可归入本人声纹，选择「合并」可将两位其他说话人合为一人。",
    "Find a person" to "搜索说话人",
    "Recurring unknown speakers will appear here." to "多次出现的陌生说话人会显示在这里。",
    "Wrong" to "认错了",
    "Name" to "姓名",
    "Save" to "保存",
    "Cancel" to "取消",
    "Rename" to "重命名",
    "Merge" to "合并",
    "Forget" to "移除",
    "This is me · merge into owner" to "这是我，合并到本人",
    "Unassigned voice clip" to "待确认的声音片段",
    "This clip was not confidently matched. Assign it to you or create a named person." to "无法确定这是谁的声音。可将片段归入本人，或新建说话人。",
    "Play sample" to "播放样本",
    "This is me · assign to owner" to "这是我，归入本人",
    "Create person named" to "新说话人姓名",
    "Create named person" to "新建说话人",
    "SERVICES" to "服务",
    "Speech Recognition" to "语音识别",
    "Summaries" to "摘要生成",
    "Note sync" to "笔记同步",
    "Voice ID" to "声纹识别",
    "Error logs" to "错误日志",
    "Recent technical failures" to "查看近期错误",
    "Developer reset" to "开发者重置",
    "Local data and preferences" to "本地数据和偏好设置",
    "No errors have been recorded." to "暂无错误记录。",
    "Queue log" to "队列日志",
    "Clears the visible processing history only. Recordings and completed memories remain." to "仅清除处理记录，保留录音和已生成的笔记。",
    "Voice identity" to "声纹数据",
    "Clear local voice identity and people. Remote voiceprints are retained." to "清除本地声纹和说话人信息，保留云端声纹。",
    "Full development reset" to "完整重置",
    "Clear local recordings, notes and preferences. Provider configuration and remote copies are retained." to "清除本地录音、笔记和偏好设置，保留服务配置和云端副本。",
    "APP COLORS" to "应用配色",
    "Ink" to "墨黑",
    "Paper" to "纸白",
    "Pink Press" to "粉色画报",
    "Deep sea" to "深海",
    "Matcha" to "抹茶",
    "Clear the queue display, or return the app to a clean development baseline." to "可单独清除队列日志或声纹，也可以完整重置本地数据。",
    "This cannot be undone from the app." to "此操作无法撤销。",
    "Queue log cleared" to "队列日志已清除",
    "Voice identity cleared; re-enrol in Owner settings" to "声纹已清除，可在「我的声纹」中重新录入",
    "Local reset complete" to "已重置本地数据",
    "Resetting…" to "正在重置…",
    "Confirm reset" to "确认重置",
    "Clear queue log" to "清除队列日志",
    "Delete voice identity" to "删除声纹数据",
    "Run full development reset" to "执行完整重置",
    "READY" to "已配置",
    "NOT SET" to "未配置",
    "No recordings yet" to "暂无录音",
    "■  STOP" to "■  停止",
    "▶  PLAY AUDIO" to "▶  播放录音",
    "Audio unavailable" to "音频不可用",
    "Resetting Nolee…" to "正在重置 Nolee…",
    "Please keep the app open" to "请保持应用开启",
    "Work" to "工作",
    "Personal" to "个人",
    "Ambient" to "背景",
    "Unsorted" to "未分类",
    "Local" to "本地",
    "Recording" to "录音",
    "Summary" to "摘要",
    "Key points" to "要点",
    "Action items" to "待办事项",
    "Transcript" to "转写全文",
    "Processing warnings" to "处理提示",
    "Confirmed" to "已确认",
    "Provisional" to "待确认",
    "Queued" to "排队中",
    "Processing" to "处理中",
    "Waiting to retry" to "等待重试",
    "Completed" to "已完成",
    "Failed" to "失败",
    "Saving audio locally" to "正在本地保存录音",
    "Saved offline" to "已离线保存",
    "Archive failed. Raw audio retained." to "归档失败，已保留原始录音。",
    "Transcribing and organising recording" to "正在转写并整理录音",
    "Waiting for processor" to "等待处理",
    "Local only" to "仅保存在本地",
    "Audio retained · no speech" to "未识别到语音，已保留录音",
    "Saved and synced" to "已保存并同步",
    "Saved locally" to "已保存到本地",
    "GitHub sync pending" to "等待同步到 GitHub",
    "Automatic recording" to "自动录音",
    "Nolee auto record" to "Nolee 自动录音",
    "Listening for speech" to "正在等待语音",
    "Recording — tap Stop in Nolee Notetaker" to "正在录音，点按 Nolee 录音笔中的停止按钮",
    "Recording processing" to "录音处理",
    "Nolee Notetaker" to "Nolee 录音笔",
    "Every morning, I check the weather, make coffee, and plan the day ahead." to "每天早上，我会看看天气，冲一杯咖啡，再安排好一天的事情。",
    "Could you remind me to bring the blue folder when I leave the house?" to "出门的时候，能不能提醒我带上那个蓝色的文件夹？",
    "Quiet voices, quick questions, and joyful laughter all sound different." to "轻声细语、急切的提问和开心的笑声，听起来各不相同。",
)
