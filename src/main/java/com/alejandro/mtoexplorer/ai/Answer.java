package com.alejandro.mtoexplorer.ai;

/** Lo que contesta el asistente y la conversación a la que pertenece. */
public record Answer(String conversation, String text) {
}
