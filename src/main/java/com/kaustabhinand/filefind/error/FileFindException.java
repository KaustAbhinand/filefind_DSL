package com.kaustabhinand.filefind.error;

/** Any user-facing FileFind error (syntax or runtime). */
public class FileFindException extends RuntimeException {
    public FileFindException(String message) {
        super(message);
    }
}