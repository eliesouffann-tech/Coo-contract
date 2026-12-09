package com.nova.ai.tools

import com.nova.ai.ai.AiToolSpec

/** Holds every registered tool. Only tools of enabled agents are exposed to the model. */
class ToolRegistry(tools: Collection<NovaTool>) {
    private val byName = tools.associateBy { it.name }
    init { require(byName.size == tools.size) { "Duplicate tool names" } }

    val all: List<NovaTool> get() = byName.values.sortedBy { it.name }
    operator fun get(name: String): NovaTool? = byName[name]

    fun specs(disabledAgents: Set<String>): List<AiToolSpec> = all
        .filter { it.agent.name !in disabledAgents }
        .map { AiToolSpec(it.name, it.description, it.schema) }

    fun byAgent(agent: AgentId) = all.filter { it.agent == agent }
}
