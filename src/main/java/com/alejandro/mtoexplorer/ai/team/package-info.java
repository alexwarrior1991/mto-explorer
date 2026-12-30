/**
 * Fase 9. Un equipo de agentes que contesta preguntas sobre los maestros: un coordinador reparte
 * la pregunta entre los especialistas, cada uno con sus herramientas, y un redactor une lo que encuentran. La
 * respuesta se comprueba con los datos y, si algo no sale de ellos, un corrector la arregla. Si la pregunta se
 * apoya en otra anterior, un intérprete la completa antes de nada.
 *
 * <pre>
 * TeamService → TeamGate → TeamWorkflow: [ Interpreter ] → Settle
 *                             (si la conversación ya ha empezado)
 *               → Coordinator → Plan → [ NextTask → un especialista → WriteDown ] → [ Writer ]
 *                                     (una vuelta por encargo del plan)         (si hay varios hallazgos)
 *               → Check → [ Corrector → Check ]
 *                         (si algo no está en los datos; dos vueltas como mucho)
 * </pre>
 *
 * <p>Un agente es una interfaz, como {@code MasterAssistant}, cuyo método lleva {@code @Agent}: además de
 * llamarse, se puede meter en un flujo. Su resultado se guarda con el nombre de su {@code outputKey}, y el
 * siguiente agente lo recibe en el parámetro que se llame igual.
 *
 * <p>Lo que cambia respecto al asistente de la fase 5:
 * <ul>
 *   <li><b>Sin memoria.</b> Por defecto, la extensión da a todos los agentes la misma memoria, así que uno
 *       vería los mensajes de otro, y una pregunta los de la anterior. Cada agente lleva
 *       {@code chatMemoryProviderSupplier = NoChatMemoryProviderSupplier.class}: solo sabe lo que recibe.
 *   <li><b>Otra clase generada.</b> La configuración de Fault Tolerance va con
 *       {@code "…ProfileSpecialist$$QuarkusAgentImpl/investigate"}; con {@code $$QuarkusImpl}, la del
 *       asistente, no se aplica y no avisa.
 * </ul>
 */
package com.alejandro.mtoexplorer.ai.team;
