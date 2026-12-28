package com.alejandro.mtoexplorer.repository.criteria;

/**
 * Un campo por el que se puede contar, filtrar o medir. Las consultas se construyen con texto, así que
 * lo que entra en ellas no puede ser lo que alguien escriba: los que implementan esta interfaz son
 * enums, y su HQL está escrito aquí. Quien pregunta elige una constante; el valor que busca va siempre
 * como parámetro.
 */
public interface QueryField {

    /** La expresión HQL, con los alias de la consulta de su repositorio. */
    String hql();
}
