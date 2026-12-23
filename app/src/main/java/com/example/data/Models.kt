package com.example.data

import androidx.annotation.Keep
import androidx.compose.runtime.Immutable
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

sealed interface UiState<out T> {
    data object Loading : UiState<Nothing>
    data class Success<T>(val data: T) : UiState<T>
    data class Error(val message: String) : UiState<Nothing>
}

enum class CaptureType(val value: String, val label: String) {
    URL("url", "Link"),
    IMAGE("image", "Image"),
    TEXT("text", "Note"),
    KEEP("keep", "Keep"),
    DOCUMENT("document", "Doc"),
    AUDIO("audio", "Voice");

    companion object {
        fun fromValue(raw: String?): CaptureType =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: TEXT
    }
}

enum class EnrichmentStatus(val value: String) {
    PENDING("pending"),
    ENRICHED("enriched"),
    FAILED("failed");

    companion object {
        fun fromValue(raw: String?): EnrichmentStatus =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: PENDING
    }
}

enum class ProjectStatus(val value: String, val label: String) {
    IN_PROGRESS("in_progress", "In Progress"),
    IDEA("idea", "Idea"),
    COMPLETED("completed", "Completed");

    companion object {
        fun fromValue(raw: String?): ProjectStatus =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: IN_PROGRESS
    }
}

enum class CoverStyle(val value: String, val label: String) {
    STUDIO("studio", "Studio"),
    RUNNER("runner", "Runner"),
    TRAVEL("travel", "Travel"),
    MINIMAL("minimal", "Minimal"),
    FOREST("forest", "Forest"),
    SUNSET("sunset", "Sunset");

    companion object {
        fun fromValue(raw: String?): CoverStyle =
            entries.firstOrNull { it.value.equals(raw, ignoreCase = true) } ?: STUDIO
    }
}

enum class MemoryIntent(val value: String, val label: String) {
    INSPIRATION("inspiration", "Inspiration"),
    REFERENCE("reference", "Reference"),
    IDEA("idea", "Idea"),
    ACTION("action", "Action"),
    REFLECTION("reflection", "Reflection");

    companion object {
        fun fromValue(raw: String?): MemoryIntent? =
            entries.firstOrNull { it.value.equals(raw?.trim(), ignoreCase = true) }
    }
}

enum class ClassificationState(val value: String, val label: String) {
    UNCLASSIFIED("unclassified", "Unclassified"),
    AUTO_APPLIED("auto_applied", "Auto-classified"),
    NEEDS_REVIEW("needs_review", "Needs review"),
    USER_CONFIRMED("user_confirmed", "Confirmed");

    companion object {
        fun fromValue(raw: String?): ClassificationState =
            entries.firstOrNull { it.value.equals(raw?.trim(), ignoreCase = true) } ?: UNCLASSIFIED
    }
}

enum class ClusterColorToken(val value: String) {
    FOREST("forest"),
    AMBER("amber"),
    LAVENDER("lavender"),
    SAGE("sage"),
    TERRACOTTA("terracotta"),
    SLATE("slate");

    companion object {
        fun fromValue(raw: String?): ClusterColorToken =
            entries.firstOrNull { it.value.equals(raw?.trim(), ignoreCase = true) } ?: FOREST
    }
}

enum class ClusterIconKey(val value: String) {
    SPARKLES("sparkles"),
    ARCHITECTURE("architecture"),
    LIGHTBULB("lightbulb"),
    PALETTE("palette"),
    BOOK("book"),
    COMPASS("compass"),
    CODE("code"),
    LEAF("leaf"),
    HEART("heart"),
    FOLDER("folder");

    companion object {
        fun fromValue(raw: String?): ClusterIconKey =
            entries.firstOrNull { it.value.equals(raw?.trim(), ignoreCase = true) } ?: SPARKLES
    }
}

@Keep
@IgnoreExtraProperties
data class SmartCategory(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val description: String = "",
    val iconKey: String = ClusterIconKey.SPARKLES.value,
    val colorToken: String = ClusterColorToken.FOREST.value,
    val keywords: List<String> = emptyList(),
    val userEdited: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun iconKeyEnum(): ClusterIconKey = ClusterIconKey.fromValue(iconKey)
    fun colorTokenEnum(): ClusterColorToken = ClusterColorToken.fromValue(colorToken)
}

@Immutable
data class AutoClassificationStatus(
    val isRunning: Boolean = false,
    val stageLabel: String? = null,
    val classifiedCount: Int = 0,
    val totalCount: Int = 0,
    val reviewQueueCount: Int = 0
)

@Keep
@IgnoreExtraProperties
data class MemoryItem(
    @DocumentId val id: String = "",
    val userId: String = "",
    val type: String = CaptureType.TEXT.value,
    val title: String = "",
    val rawUrl: String? = null,
    val sourceDomain: String? = null,
    val rawText: String? = null,
    val imageUrl: String? = null,
    val imageBase64Thumbnail: String? = null,
    val userWhisper: String? = null,
    val aiSummary: String = "",
    val aestheticOrTone: String? = null,
    val concepts: List<String> = emptyList(),
    val entities: List<String> = emptyList(),
    val nuggets: List<String> = emptyList(),
    val relatedItemIds: List<String> = emptyList(),
    val relatedBridges: List<String> = emptyList(),
    val enrichmentStatus: String = EnrichmentStatus.PENDING.value,
    val bookmarked: Boolean = false,
    val categoryId: String? = null,
    val categoryName: String? = null,
    val intent: String? = null,
    val classificationConfidence: Double? = null,
    val classificationState: String? = null,
    val classificationLocked: Boolean = false,
    val suggestedProjectId: String? = null,
    val suggestedProjectReason: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun captureTypeEnum(): CaptureType = CaptureType.fromValue(type)
    fun enrichmentStatusEnum(): EnrichmentStatus = EnrichmentStatus.fromValue(enrichmentStatus)
    fun intentEnum(): MemoryIntent? = MemoryIntent.fromValue(intent)
    fun classificationStateEnum(): ClassificationState = ClassificationState.fromValue(classificationState)
}

@Keep
@IgnoreExtraProperties
data class ProjectLens(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "",
    val subtitle: String = "",
    val brainDump: String = "",
    val notes: List<String> = emptyList(),
    val status: String = ProjectStatus.IN_PROGRESS.value,
    val coverStyle: String = CoverStyle.STUDIO.value,
    val aiSynthesis: String = "",
    val matchedItemIds: List<String> = emptyList(),
    val matchedBridges: List<String> = emptyList(),
    val pinnedItemIds: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
) {
    fun statusEnum(): ProjectStatus = ProjectStatus.fromValue(status)
    fun coverStyleEnum(): CoverStyle = CoverStyle.fromValue(coverStyle)
}

@Keep
@IgnoreExtraProperties
data class MemoryCollision(
    @DocumentId val id: String = "",
    val userId: String = "",
    val itemAId: String = "",
    val itemATitle: String = "",
    val itemBId: String = "",
    val itemBTitle: String = "",
    val headline: String = "",
    val synthesis: String = "",
    val conceptTags: List<String> = emptyList(),
    val dismissed: Boolean = false,
    @ServerTimestamp val createdAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class WorldChatMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val threadId: String = DEFAULT_CHAT_THREAD_ID,
    val role: String = "user",
    val text: String = "",
    val citedItemIds: List<String> = emptyList(),
    val ideaTitle: String? = null,
    val ideaBody: String? = null,
    val ideaTags: List<String> = emptyList(),
    @ServerTimestamp val createdAt: Timestamp? = null
) {
    fun normalizedThreadId(): String = threadId.ifBlank { DEFAULT_CHAT_THREAD_ID }
}

@Keep
@IgnoreExtraProperties
data class ChatThreadMeta(
    @DocumentId val id: String = "",
    val userId: String = "",
    val threadId: String = "",
    val customTitle: String? = null,
    val autoTitle: String? = null,
    val pinned: Boolean = false,
    val lastMessagePreview: String? = null,
    val messageCount: Int? = null,
    val lastMessageAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null
)

data class ChatThreadSummary(
    val threadId: String,
    val title: String,
    val lastMessagePreview: String,
    val messageCount: Int,
    val updatedAtMillis: Long,
    val pinned: Boolean = false,
    val customTitle: String? = null
)

const val DEFAULT_CHAT_THREAD_ID = "default"
