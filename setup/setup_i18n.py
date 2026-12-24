"""Strings for the local setup window. Keep provider values and identifiers unchanged."""
import re

ZH = {
    "Doubao resource ID": "豆包资源 ID",
    "Hotword ID": "热词表 ID",
    "Custom speech URL": "自定义语音识别地址",
    "Speech model": "语音识别模型",
    "Speech API key": "语音识别 API 密钥",
    "Provider URL": "服务地址",
    "Model": "模型",
    "Reasoning effort": "推理强度",
    "Summary prompt": "摘要提示词",
    "GitHub owner": "GitHub 用户或组织",
    "Repository": "仓库名",
    "Branch": "分支",
    "Local retention (days)": "本地保留天数",
    "Tencent secret ID": "腾讯云 SecretId",
    "Tencent secret key": "腾讯云 SecretKey",
    "Region": "地域",
    "Voiceprint group": "声纹组",
    "Enable Nolee Talk": "启用语音对话",
    "Speech": "语音识别",
    "Summaries": "AI 摘要",
    "Private notes": "私密笔记",
    "Voice ID": "声纹识别",
    "Talk": "语音对话",
    "Create key": "创建密钥",
    "Create token": "创建令牌",
    "Transcription and summaries": "语音转写与 AI 摘要",
    "Doubao API key": "豆包 API 密钥",
    "DeepSeek API key": "DeepSeek API 密钥",
    "Summary API key": "摘要服务 API 密钥",
    "Sync notes to a private GitHub repository": "将笔记同步到 GitHub 私有仓库",
    "GitHub token": "GitHub 令牌",
    "Advanced Settings": "高级设置",
    "Back to setup": "返回设置",
    "Stop recording before applying. This replaces all settings and may upload pending recordings.": "应用前请先停止录音。此操作将替换所有服务配置，并可能上传待处理的录音。",
    "For custom speech, clear the Doubao key and fill in the custom URL, model and key.": "如需使用其他语音识别服务，请先清空豆包密钥，再填写自定义地址、模型和密钥。",
    "Enter the matching key on the main screen. Changing the provider URL clears the previous key.": "请在主界面填写对应的密钥。更改服务地址会清空原有密钥。",
    "Use a private repository with an existing branch. Set retention to 0 to keep synced recordings indefinitely.": "请选择私有仓库中已有的分支。保留天数设为 0 时，已同步的录音会一直保留在设备上。",
    "Use restricted Tencent credentials. Enroll speakers only with their consent.": "请使用权限受限的腾讯云密钥。录入声纹前请先征得本人同意。",
    "Activate Nolee AI in Launcher before enabling Talk.": "开启语音对话前，请先在启动器中激活 Nolee AI。",
    "Choose your repository in Advanced Settings > Private notes.": "请在「高级设置 → 私密笔记」中指定仓库。",
    "Doubao": "豆包",
    "Test selected providers": "测试已选服务",
    "Apply and restart": "应用并重启",
    "Incomplete AI setup": "AI 设置未完成",
    "Transcription and summaries need both a speech key and a summary key. Continue with limited features?": "语音转写和摘要需要分别填写密钥。是否继续使用部分功能？",
    "Provider checks": "测试服务",
    "Send sample text, silence and/or a repository metadata request to configured services? Charges may apply.": "是否向已配置的服务发送测试文本、静音片段或仓库信息查询请求？可能会产生费用。",
    "Results": "测试结果",
    "Local only. No probes selected.": "仅使用本地录音，未选择测试服务。",
    "Replace configuration": "替换配置",
    "Restart Notetaker and replace all provider settings? Future recordings and pending work can go to enabled providers.": "是否重启应用并替换所有服务配置？新录音和待处理的内容可能会发送给已启用的服务。",
    "Encrypted settings imported.": "已导入加密配置。",
    "Provider check": "服务检查",
    "Setup": "设置",
    "Check provider settings.": "请检查服务配置。",
    "Check USB, network and provider settings. Import status unknown.": "无法确认是否导入成功，请检查 USB 连接、网络和服务配置。",
    "Use 0 for unlimited retention or a number of days up to 9999.": "请填写 0 至 9999 的保留天数，0 表示永久保留。",
    "Complete or clear GITHUB_OWNER GITHUB_REPO GITHUB_TOKEN": "请填写完整的 GitHub 仓库信息和令牌，或关闭同步。",
    "Complete or clear TENCENT_SECRET_ID TENCENT_SECRET_KEY TENCENT_VOICEPRINT_GROUP": "请填写或清空腾讯云 SecretId、SecretKey 和声纹组。",
    "Use a plain GitHub owner and repository name.": "请填写 GitHub 用户或组织名和仓库名，不要填写网址。",
    "Use one speech provider. Custom speech requires an HTTPS base and model.": "只能选择一个语音识别服务。自定义服务需要 HTTPS 地址和模型名。",
    "Use an HTTPS API base without credentials or query, and a model ID.": "请输入不含密钥和查询参数的 HTTPS 地址，并填写模型名。",
    "Use a private GitHub repository for notes.": "请使用 GitHub 私有仓库存放笔记。",
    "Complete the GitHub token and repository in Private notes or turn off sync.": "请在「私密笔记」中填好 GitHub 令牌及仓库信息，或关闭同步。",
    "Talk accepts true or false.": "请选择是否启用语音对话。",
    "Import unconfirmed. Check device unlock and Android Keystore.": "无法确认导入结果，请检查设备解锁状态和 Android 密钥库。",
    "ADB failed. Check USB authorization and the Open debug install.": "ADB 连接失败，请检查 USB 调试授权及调试版应用的安装情况。",
    "Custom STT requires a spoken device test": "请在设备上录一段语音来测试自定义语音识别服务。",
    "GitHub private repo found": "已找到 GitHub 私有仓库",
    "Connection failed or timed out": "连接失败或超时",
    "Unexpected response format": "返回的数据格式异常",
    "unconfirmed": "未确认",
    "Nolee Notetaker": "Nolee 智能笔记",
    "{speech} transcribes audio. {summary} summarizes transcripts.": "{speech} 负责语音转写，{summary} 负责生成摘要。",
    "On GitHub, choose \"Only select repositories\" and select {owner}/{name}. Check Contents is Read and write, review expiration, then generate and paste the token here.": "在 GitHub 中选择 “Only select repositories”，勾选 {owner}/{name}。确认 Contents 为 Read and write，检查有效期，生成令牌后粘贴到此处。"
}


def translator(language):
    def translate(text):
        if language != "zh-CN":
            return text
        if text.startswith("Doubao silence probe "):
            return "豆包静音测试：" + translate(text.split()[-1])
        result = re.fullmatch(r"(.+) — (\d+/4) checks, (\w+) in, (\w+) out", text)
        if result:
            return "{} — 通过 {} 项检查，输入 {}、输出 {} 个 token".format(*result.groups())
        if text.startswith("HTTP "):
            return text.replace("check key, model, region and balance", "请检查密钥、模型、地域及余额")
        return ZH.get(text, text)
    return translate
