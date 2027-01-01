package me.ash.reader.infrastructure.net.openai

private val THINK_BLOCK_REGEX = Regex("(?is)<think>.*?</think>")
private val DANGLING_THINK_REGEX = Regex("(?is)<think>.*$")

private val THINKING_DISABLED_HOSTS =
    listOf("api.deepseek.com", "volces.com", "bigmodel.cn", "moonshot.cn")
private val ENABLE_THINKING_FALSE_HOSTS =
    listOf("dashscope.aliyuncs.com", "siliconflow.cn")

fun resolveDisabledThinkingConfig(baseUrl: String): ChatThinkingConfig? {
    val normalized = baseUrl.trim()
    val supportsThinkingObject =
        THINKING_DISABLED_HOSTS.any { host -> normalized.contains(host, ignoreCase = true) }
    return if (supportsThinkingObject) ChatThinkingConfig(type = "disabled") else null
}

fun resolveDisabledEnableThinking(baseUrl: String): Boolean? {
    val normalized = baseUrl.trim()
    return if (
        ENABLE_THINKING_FALSE_HOSTS.any { host -> normalized.contains(host, ignoreCase = true) }
    ) {
        false
    } else {
        null
    }
}

fun supportsThinkingToggle(baseUrl: String): Boolean {
    val normalized = baseUrl.trim()
    return THINKING_DISABLED_HOSTS.any { host -> normalized.contains(host, ignoreCase = true) } ||
        ENABLE_THINKING_FALSE_HOSTS.any { host -> normalized.contains(host, ignoreCase = true) }
}

fun stripThinkTags(rawContent: String): String =
    rawContent
        .replace(THINK_BLOCK_REGEX, "")
        .replace(DANGLING_THINK_REGEX, "")
        .trim()
