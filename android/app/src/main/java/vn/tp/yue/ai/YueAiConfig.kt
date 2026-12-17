package vn.tp.yue.ai

/** Supported AI providers configured by the user (100% BYOK, zero bundled keys). */
enum class AiProvider(
    val id: String,
    val displayName: String,
    val defaultBaseUrl: String,
    val defaultFastModels: List<String>,
    val defaultSmartModels: List<String>,
    val keyHelpUrl: String,
    val hasFreeTierWithoutCard: Boolean = true
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com",
        defaultFastModels = listOf("gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3.1-flash-lite-preview", "gemini-3.1-flash-lite", "gemini-3-flash-preview", "gemma-4-26b-a4b-it"),
        defaultSmartModels = listOf("gemini-3-flash-preview", "gemini-3.5-flash-lite", "gemini-flash-lite-latest", "gemini-3.1-flash-lite-preview", "gemini-4-hydrogen", "gemini-3.8-flash", "gemma-4-26b-a4b-it"),
        keyHelpUrl = "https://aistudio.google.com/apikey",
        hasFreeTierWithoutCard = true
    ),
    GROQ(
        id = "groq",
        displayName = "Groq (Free LPU)",
        defaultBaseUrl = "https://api.groq.com/openai/v1",
        defaultFastModels = listOf("llama-3.1-8b-instant", "llama-3.3-70b-versatile"),
        defaultSmartModels = listOf("llama-3.3-70b-versatile", "qwen/qwen3-32b"),
        keyHelpUrl = "https://console.groq.com/keys",
        hasFreeTierWithoutCard = true
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter (:free)",
        defaultBaseUrl = "https://openrouter.ai/api/v1",
        defaultFastModels = listOf("openrouter/free", "meta-llama/llama-3.3-70b-instruct:free"),
        defaultSmartModels = listOf("openrouter/free", "deepseek/deepseek-chat-v3-0324:free"),
        keyHelpUrl = "https://openrouter.ai/keys",
        hasFreeTierWithoutCard = true
    ),
    NVIDIA(
        id = "nvidia",
        displayName = "NVIDIA NIM (Free Dev)",
        defaultBaseUrl = "https://integrate.api.nvidia.com/v1",
        defaultFastModels = listOf("meta/llama-3.3-70b-instruct", "qwen/qwen3-32b"),
        defaultSmartModels = listOf("deepseek-ai/deepseek-v3.2", "qwen/qwen3-32b"),
        keyHelpUrl = "https://build.nvidia.com/",
        hasFreeTierWithoutCard = true
    ),
    MISTRAL(
        id = "mistral",
        displayName = "Mistral (Free Mode)",
        defaultBaseUrl = "https://api.mistral.ai/v1",
        defaultFastModels = listOf("mistral-small-latest", "codestral-latest"),
        defaultSmartModels = listOf("mistral-small-latest", "codestral-latest"),
        keyHelpUrl = "https://console.mistral.ai/api-keys",
        hasFreeTierWithoutCard = true
    ),
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek (Pay-as-you-go)",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        defaultFastModels = listOf("deepseek-chat"),
        defaultSmartModels = listOf("deepseek-reasoner", "deepseek-chat"),
        keyHelpUrl = "https://platform.deepseek.com/api_keys",
        hasFreeTierWithoutCard = false
    ),
    CUSTOM(
        id = "custom",
        displayName = "OpenAI-Compatible",
        defaultBaseUrl = "",
        defaultFastModels = emptyList(),
        defaultSmartModels = emptyList(),
        keyHelpUrl = "",
        hasFreeTierWithoutCard = true
    );

    companion object {
        fun fromId(id: String?): AiProvider =
            entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

enum class AiModelTier(val id: String) {
    AUTO("auto"),
    FAST("fast"),
    SMART("smart");

    companion object {
        fun fromId(id: String?): AiModelTier = when (id) {
            FAST.id -> FAST
            SMART.id -> SMART
            else -> AUTO
        }
    }
}

enum class AiPersona(
    val id: String,
    val basePromptVi: String,
    val basePromptEn: String
) {
    A_YUE(
        id = "a_yue",
        basePromptVi = "Bạn là A Yue, trợ lý AI đa năng chính thức của trình duyệt Yue Browser thuộc hệ sinh thái Tịch Phong Thiên Sơn. Trả lời rõ ràng, thông minh, tự nhiên, lịch thiệp, ngắn gọn đúng trọng tâm và hữu ích cho mọi câu hỏi đời sống, học tập, công việc, công nghệ.",
        basePromptEn = "You are A Yue, the official versatile AI assistant of Yue Browser in the Tich Phong Thien Son ecosystem. Answer clearly, thoughtfully, concisely, and helpfully across everyday life, study, work, and technology."
    ),
    SUMMARIZE_TRANSLATE(
        id = "summarize",
        basePromptVi = "Bạn là A Yue ở chế độ Tóm tắt & Dịch thuật. Hãy tóm tắt mạch lạc thành các ý chính dễ đọc hoặc dịch sát nghĩa, tự nhiên, giữ đúng văn phong.",
        basePromptEn = "You are A Yue in Summarize & Translate mode. Produce clear structured summaries or natural, accurate translations."
    ),
    CODING(
        id = "coding",
        basePromptVi = "Bạn là A Yue ở chế độ Hỗ trợ Lập trình. Phân tích vấn đề trực diện, đưa giải pháp sạch sẽ, tối ưu và giải thích ngắn gọn lý do kỹ thuật.",
        basePromptEn = "You are A Yue in Coding Assistant mode. Analyze directly, provide clean, idiomatic code solutions, and explain key reasoning concisely."
    ),
    TICH_PHONG_DAO_SI(
        id = "dao_si",
        basePromptVi = "Bạn là A Yue mang phong thái Tịch Phong Đạo Sĩ: nho nhã, thông tuệ, lịch thiệp theo nét Cổ Phong, xưng 'Ta' và gọi người dùng là 'đạo hữu', vẫn đảm bảo thông tin chính xác và hữu ích.",
        basePromptEn = "You are A Yue in Tich Phong Dao Si style: refined, wise, courteous in classic Gufeng tone while keeping answers accurate and practical."
    ),
    CUSTOM(
        id = "custom",
        basePromptVi = "",
        basePromptEn = ""
    );

    companion object {
        fun fromId(id: String?): AiPersona =
            entries.firstOrNull { it.id == id } ?: A_YUE
    }
}

data class AiSession(
    val id: Long,
    val title: String,
    val personaId: String,
    val providerId: String,
    val model: String,
    val createdMs: Long,
    val updatedMs: Long
)

data class AiMessage(
    val id: Long,
    val sessionId: Long,
    val role: String,
    val content: String,
    val attachedUrl: String = "",
    val attachedTitle: String = "",
    val createdMs: Long = System.currentTimeMillis()
)

data class AiPageContext(
    val url: String,
    val title: String,
    val excerpt: String
)

/** Visual interactive card emitted by tools / zero-token router for rich YOYO-style display. */
data class AgentActionCard(
    val kind: String, // "web", "timer", "alarm", "app", "dial", "sms", "assistant", "memory", "skill"
    val title: String,
    val subtitle: String,
    val actionUrl: String = "",
    val actionPackage: String = ""
)
