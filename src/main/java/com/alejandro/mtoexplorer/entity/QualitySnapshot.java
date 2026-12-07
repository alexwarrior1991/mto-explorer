package com.alejandro.mtoexplorer.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;

/**
 * La calidad de un paquete un día concreto: la foto que saca {@code QualitySnapshotJob}. A diferencia
 * del resto de tablas, no es una copia del Excel y no se borra al importar: es el histórico.
 *
 * <p>Se llama {@code snapshotDate} y no {@code day} porque {@code day} es una función de HQL.
 */
@Entity
@Table(name = "quality_snapshot")
public class QualitySnapshot extends BaseEntity {

    public LocalDate snapshotDate;
    public Instant takenAt;
    public String ep;
    public long profiles;
    public long profilesToReview;
    public long cantilevers;
    public long cantileversToReview;
    public long unrecognized;
}
