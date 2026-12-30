package com.alejandro.mtoexplorer.ai.team;

/** La respuesta y el id de su conversación: el que hay que mandar para seguir preguntando. */
public record TeamReply(String conversation, TeamAnswer answer) {
}
