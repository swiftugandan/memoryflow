package com.example.ui.shell

import com.example.domain.DailyDotCardModel
import com.example.domain.DailyDotKind
import com.example.ui.MemoryFlowViewModel

/**
 * Pure navigation & side-effect router for Daily Dot primary and secondary CTAs.
 */
internal object DailyDotActionRouter {

    fun handlePrimary(
        dot: DailyDotCardModel,
        useNavRail: Boolean,
        viewModel: MemoryFlowViewModel,
        onNavigateDiscover: () -> Unit,
        onOpenProject: (projectId: String, useNavRail: Boolean) -> Unit,
        onOpenSeededChat: (prompt: String, seedItemIds: List<String>, threadTitle: String?) -> Unit,
        onOpenArchiveForEntity: (String) -> Unit
    ) {
        when (dot.kind) {
            DailyDotKind.COLLISION_SPARK -> onNavigateDiscover()
            DailyDotKind.TOPIC_MOMENTUM -> {
                val topic = dot.topicLabel ?: dot.headline
                viewModel.createProjectFromMomentum(
                    topic = topic,
                    itemIds = dot.relatedItemIds,
                    onCreated = { id -> onOpenProject(id, useNavRail) }
                )
            }
            DailyDotKind.TIME_CAPSULE_ECHO -> {
                onOpenSeededChat(
                    dot.chatSeedPrompt
                        ?: "Compare these two memories from different eras in my archive and highlight the hidden thread connecting them.",
                    dot.relatedItemIds,
                    dot.chatThreadTitle
                )
            }
            DailyDotKind.PROJECT_BRIDGE -> {
                val pid = dot.projectId
                val iid = dot.primaryItemId
                if (!pid.isNullOrBlank() && !iid.isNullOrBlank()) {
                    viewModel.pinItemToProjectById(pid, iid)
                    viewModel.dismissDailyDot(dot)
                }
            }
            DailyDotKind.BRIDGE_ENTITY -> {
                val entity = dot.entityName
                if (!entity.isNullOrBlank()) {
                    onOpenArchiveForEntity(entity)
                }
            }
        }
    }

    fun handleSecondary(
        dot: DailyDotCardModel,
        onOpenSeededChat: (prompt: String, seedItemIds: List<String>, threadTitle: String?) -> Unit,
        onOpenArchiveForConcept: (String) -> Unit,
        onOpenItemDetail: (String) -> Unit,
        onOpenEntityInChat: (entityName: String, seedIds: List<String>) -> Unit
    ) {
        when (dot.kind) {
            DailyDotKind.COLLISION_SPARK -> {
                onOpenSeededChat(
                    dot.chatSeedPrompt ?: dot.headline,
                    dot.relatedItemIds,
                    dot.chatThreadTitle
                )
            }
            DailyDotKind.TOPIC_MOMENTUM -> {
                val topic = dot.topicLabel
                if (!topic.isNullOrBlank()) {
                    onOpenArchiveForConcept(topic)
                }
            }
            DailyDotKind.TIME_CAPSULE_ECHO -> {
                dot.secondaryItemId?.let(onOpenItemDetail)
            }
            DailyDotKind.PROJECT_BRIDGE -> {
                dot.primaryItemId?.let(onOpenItemDetail)
            }
            DailyDotKind.BRIDGE_ENTITY -> {
                val entity = dot.entityName
                if (!entity.isNullOrBlank()) {
                    onOpenEntityInChat(entity, dot.relatedItemIds)
                }
            }
        }
    }
}
