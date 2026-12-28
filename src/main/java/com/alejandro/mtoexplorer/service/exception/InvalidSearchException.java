package com.alejandro.mtoexplorer.service.exception;

/** Una búsqueda que no se entiende. El mensaje dice cómo arreglarla: lo lee quien la ha escrito. */
public class InvalidSearchException extends RuntimeException {

    public InvalidSearchException(String message) {
        super(message);
    }
}
