package com.example.personalaigateway

enum class AttentionMode(val label: String) {
    AVAILABLE("Available"), BUSY("Busy"), MEETING("Meeting"), SLEEPING("Sleeping"), DRIVING("Driving");

    companion object {
        fun from(value: String?): AttentionMode = entries.firstOrNull { it.name == value } ?: BUSY
    }
}

enum class RoutingRule(val label: String) {
    ASK_URGENCY("Ask / let AI judge"), ALWAYS_INTERRUPT("Always interrupt"), DEFER("Silently defer"), MUTE("Mute / drop");

    companion object {
        fun from(value: String?): RoutingRule = entries.firstOrNull { it.name == value } ?: ASK_URGENCY
    }
}

data class PersonPolicy(val name: String, val phone: String = "", val rule: RoutingRule = RoutingRule.ALWAYS_INTERRUPT)
