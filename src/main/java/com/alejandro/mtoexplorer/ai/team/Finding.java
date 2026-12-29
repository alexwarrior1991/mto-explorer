package com.alejandro.mtoexplorer.ai.team;

/** Lo que ha contestado un especialista a su encargo. */
public record Finding(Specialist specialist, String task, String text) {
}
