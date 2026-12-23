package com.example.ai.agent

import com.google.firebase.ai.type.FunctionDeclaration
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool

/**
 * Gemini native function-calling tool declarations for Talk to Your World.
 */
internal object ChatToolDeclarations {

    private val semanticSearchArchive = FunctionDeclaration(
        name = "semantic_search_archive",
        description = "Search the user's entire MemoryFlow corpus by meaning and keywords (hybrid vector + lexical search) for saved links, notes, Keep notes, or images not in the pre-loaded digest.",
        parameters = mapOf(
            "query" to Schema.string("Concept, theme, metaphor, person, or keywords to search by meaning"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val browseCategory = FunctionDeclaration(
        name = "browse_category",
        description = "Browse memories organized into a specific emergent Smart Cluster / Category spotted in the Archive World Map.",
        parameters = mapOf(
            "category" to Schema.string("Smart Category / Cluster name from the Archive World Map"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val browseIntent = FunctionDeclaration(
        name = "browse_intent",
        description = "Filter memories by functional intent type: inspiration, reference, idea, action (tasks/to-dos), or reflection.",
        parameters = mapOf(
            "intent" to Schema.string("Intent type: inspiration, reference, idea, action, or reflection"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val browseConcept = FunctionDeclaration(
        name = "browse_concept",
        description = "Browse memories belonging to a specific theme or concept spotted in the Archive World Map.",
        parameters = mapOf(
            "concept" to Schema.string("Theme or concept name from the Archive World Map"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val browseEntity = FunctionDeclaration(
        name = "browse_entity",
        description = "Trace a specific person, book, brand, place, or tool across the entire archive, returning matching memories, which Smart Clusters it spans, and co-occurring entities.",
        parameters = mapOf(
            "entity" to Schema.string("Person, book, brand, place, or tool name to trace"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val findSimilarItems = FunctionDeclaration(
        name = "find_similar_items",
        description = "Walk the on-device semantic neighborhood graph from a memory (by Ref number or title) to find closely related saves, near-duplicates, or cross-domain echoes in other clusters.",
        parameters = mapOf(
            "ref" to Schema.integer("1-based Ref number of the source memory from the digest or tool results"),
            "title_query" to Schema.string("Part of the source memory's title if Ref number is unknown"),
            "mode" to Schema.string("Filter mode: 'similar' (closely related/duplicates), 'cross_domain' (echoes in other clusters/eras), or 'all'"),
            "limit" to Schema.integer("Max neighbors to return (1 to 8)")
        ),
        optionalParameters = listOf("ref", "title_query", "mode", "limit")
    )

    private val browseTimeline = FunctionDeclaration(
        name = "browse_timeline",
        description = "Browse memories from a specific time period or era across the entire archive (e.g. '2024', 'oldest', 'last month', 'Mar 2025').",
        parameters = mapOf(
            "era_query" to Schema.string("Year, month/year, 'oldest', 'recent', 'last month', or 'last year'"),
            "limit" to Schema.integer("Max results to return (1 to 12)")
        ),
        optionalParameters = listOf("limit")
    )

    private val readFullMemory = FunctionDeclaration(
        name = "read_full_memory",
        description = "Read the full raw text, all nuggets, Why Whisper, and URL of a specific archive item by its Ref number when the short digest summary isn't detailed enough.",
        parameters = mapOf(
            "ref" to Schema.integer("1-based Ref number of the memory from the archive digest or tool results")
        )
    )

    private val inspectProject = FunctionDeclaration(
        name = "inspect_project",
        description = "Read a Project Lens's full brain dump, all evolving notes, and pinned memory titles.",
        parameters = mapOf(
            "title_query" to Schema.string("Part of the project's title to inspect")
        )
    )

    val agentTools: List<Tool> = listOf(
        Tool.functionDeclarations(
            listOf(
                semanticSearchArchive,
                browseCategory,
                browseIntent,
                browseConcept,
                browseEntity,
                findSimilarItems,
                browseTimeline,
                readFullMemory,
                inspectProject
            )
        )
    )
}
