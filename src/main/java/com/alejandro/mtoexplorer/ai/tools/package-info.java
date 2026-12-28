/**
 * Lo que los modelos pueden consultar. Cada {@code @Tool} es una función que el modelo ve por su
 * nombre, su descripción y sus parámetros ({@code @P}); cuando la necesita, pide ejecutarla con unos
 * argumentos y recibe lo que devuelve, en JSON. La descripción es lo único que el modelo sabe de la
 * herramienta: decide con ella cuándo llamarla.
 *
 * <p>Es la misma capa que {@code api/} y {@code grpc/}: sin lógica, llama a los servicios y devuelve
 * records planos. Nunca entidades: el modelo recibe JSON, y una entidad con relaciones LAZY no se
 * puede serializar (y llevaría campos que el modelo no necesita y que gastan contexto).
 *
 * <p><b>Una clase por tema</b>, porque es lo que se reparte: {@code tools = …} y {@code @ToolBox}
 * dan clases enteras, no métodos sueltos. {@code PackageTools}, {@code ProfileTools} y
 * {@code SectioningTools} son las siete del asistente de la fase 5. Las demás (contar, medir y
 * consultar el catálogo) son de la fase 9: una herramienta nueva en las tres primeras se la daría
 * también al asistente.
 *
 * <p><b>Hilos.</b> Las herramientas son bloqueantes: se ejecutan en el hilo que llamó al asistente,
 * un worker (ver {@code AssistantResource}). Los servicios son reactivos, así que cada una espera su
 * {@code Uni} con {@code ToolSupport.await}, como la importación: abre un contexto de Vert.x para la
 * sesión de Hibernate Reactive y bloquea el worker, nunca el event loop.
 *
 * <p><b>Errores.</b> Una excepción (el paquete no existe, un PK mal escrito) no rompe la petición:
 * su mensaje vuelve al modelo como resultado de la herramienta, y el modelo se lo cuenta al usuario.
 */
package com.alejandro.mtoexplorer.ai.tools;
