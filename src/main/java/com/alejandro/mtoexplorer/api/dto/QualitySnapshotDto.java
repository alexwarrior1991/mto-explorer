package com.alejandro.mtoexplorer.api.dto;

import java.time.Instant;
import java.time.LocalDate;

/**
 * La calidad de un paquete un día: la foto diaria.
 */
public record QualitySnapshotDto(LocalDate date, Instant takenAt, String ep, long profiles, long profilesToReview,
                                 long cantilevers, long cantileversToReview, long unrecognized) {
}
