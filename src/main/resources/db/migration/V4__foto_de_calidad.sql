-- La foto diaria de calidad (fase 4): cuánto quedaba por revisar o por mapear cada día, por paquete.
-- No es una copia del Excel: no se borra al importar, es el histórico.
CREATE SEQUENCE quality_snapshot_seq START WITH 1 INCREMENT BY 50;
CREATE TABLE quality_snapshot
(
    id                    BIGINT PRIMARY KEY,
    snapshot_date         DATE                     NOT NULL,
    taken_at              TIMESTAMP WITH TIME ZONE NOT NULL,
    ep                    VARCHAR(40)              NOT NULL,
    profiles              BIGINT                   NOT NULL,
    profiles_to_review    BIGINT                   NOT NULL,
    cantilevers           BIGINT                   NOT NULL,
    cantilevers_to_review BIGINT                   NOT NULL,
    unrecognized          BIGINT                   NOT NULL,
    -- Una foto por paquete y día: la segunda del mismo día sustituye a la primera.
    CONSTRAINT quality_snapshot_day_ep_uk UNIQUE (snapshot_date, ep)
);