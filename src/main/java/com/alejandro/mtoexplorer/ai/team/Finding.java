package com.alejandro.mtoexplorer.ai.team;

/** Lo que ha contestado un especialista. {@code task} es lo que se le ha pedido ({@link Briefing#task}). */
public record Finding(Specialist specialist, String task, String text) {
}
