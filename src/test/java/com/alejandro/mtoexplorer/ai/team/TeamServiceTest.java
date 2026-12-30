package com.alejandro.mtoexplorer.ai.team;

import com.alejandro.mtoexplorer.ai.AssistantUnavailableException;
import com.alejandro.mtoexplorer.ai.ScriptedChatModel;
import com.alejandro.mtoexplorer.imports.MasterFixturesResource;
import dev.langchain4j.agentic.Agent;
import dev.langchain4j.exception.ModelNotFoundException;
import dev.langchain4j.exception.RateLimitException;
import dev.langchain4j.guardrail.OutputGuardrailException;
import dev.langchain4j.model.chat.request.ChatRequest;
import dev.langchain4j.model.chat.request.json.JsonArraySchema;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import dev.langchain4j.service.output.JsonSchemas;
import io.quarkus.test.common.WithTestResource;
import io.quarkus.test.junit.QuarkusTest;
import io.smallrye.faulttolerance.api.CircuitBreakerMaintenance;
import jakarta.inject.Inject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * El equipo entero: a quién llega la pregunta, qué ve cada uno, cómo se une lo que encuentran y qué pasa si el
 * plan no vale.
 */
@QuarkusTest
@WithTestResource(MasterFixturesResource.class)
class TeamServiceTest {

    @Inject
    TeamService team;

    @Inject
    ScriptedChatModel model;

    @Inject
    TeamWorkflow workflow;

    @Inject
    CircuitBreakerMaintenance breakers;

    @BeforeEach
    void reset() {
        model.reset();
        breakers.resetAll();
    }

    /** Una pregunta suelta: cada una empieza su conversación. */
    private TeamAnswer ask(String question) {
        return team.ask("ana", null, question).answer();
    }

    private static String assignment(Specialist specialist, String task) {
        return "{\"specialist\": \"%s\", \"task\": \"%s\", \"usesPrevious\": false}".formatted(specialist, task);
    }

    /** Un encargo que necesita lo que han averiguado los anteriores. */
    private static String followUp(Specialist specialist, String task) {
        return assignment(specialist, task).replace("false", "true");
    }

    private static String plan(String... assignments) {
        return "{\"offTopic\": %s, \"tasks\": [%s]}".formatted(assignments.length == 0, String.join(", ", assignments));
    }

    /** Con un solo hallazgo no hay nada que unir: pasarlo por el redactor costaría tiempo y podría estropearlo. */
    @Test
    void whatASingleSpecialistFindsIsTheAnswer() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "¿Cuántos seccionadores hay en EP1?")))
                .callTool("countDisconnectors", "{\"by\": \"EP\", \"ep\": \"EP1\"}")
                .answer(request -> "Hay 2");

        TeamAnswer answer = ask("¿Cuántos seccionadores hay en EP1?");

        assertEquals("Hay 2", answer.text());
        Finding finding = answer.findings().getFirst();
        assertEquals(Specialist.SECTIONING, finding.specialist());
        assertEquals("¿Cuántos seccionadores hay en EP1?", finding.task());
        assertEquals("Hay 2", finding.text());
        // El coordinador no tiene herramientas: no puede contestar él.
        assertTrue(model.requests().getFirst().toolSpecifications().isEmpty());
        assertEquals(3, model.requests().size());
    }

    /** Reescribirla solo sirve para partirla: el modelo real cambió "qué vanos pasan" por "cuántos vanos pasan". */
    @Test
    void theOnlyTaskIsTheQuestionAsItWasAsked() {
        model.answer(request -> plan(assignment(Specialist.PROFILES, "¿Cuántos vanos pasan de 60 m?")))
                .answer(ScriptedChatModel::lastMessageText);

        TeamAnswer answer = ask("¿Qué vanos pasan de 60 m?");

        assertEquals("¿Qué vanos pasan de 60 m?", answer.text());
        assertEquals("¿Qué vanos pasan de 60 m?", answer.findings().getFirst().task());
    }

    /** Con la pregunta entera, el de perfiles contestaba por los seccionadores: "no hay". Había nueve. */
    @Test
    void eachSpecialistSeesOnlyItsPart() {
        model.answer(request -> plan(
                        assignment(Specialist.SECTIONING, "¿Cuántos seccionadores hay en TRACK 2 de EP1?"),
                        assignment(Specialist.PROFILES, "¿Cuántos perfiles tiene TRACK 2 de EP1?")))
                .answer(request -> "9").answer(request -> "201").answer(request -> "201 y 9");

        TeamAnswer answer = ask("¿Cuántos perfiles tiene TRACK 2 de EP1 y cuántos seccionadores?");

        // En el orden del plan, que es el que permite encadenarlos.
        assertEquals(List.of("9", "201"), answer.findings().stream().map(Finding::text).toList());
        ChatRequest sectioning = model.requests().get(1);
        assertEquals("¿Cuántos seccionadores hay en TRACK 2 de EP1?", ScriptedChatModel.lastMessageText(sectioning));
        ChatRequest profiles = model.requests().get(2);
        assertEquals("¿Cuántos perfiles tiene TRACK 2 de EP1?", ScriptedChatModel.lastMessageText(profiles));
    }

    /** Con dos condiciones ciertas a la vez, el {@code @ConditionalAgent} los lanzaría en hilos ajenos a Quarkus. */
    @Test
    void everyoneWorksOneAfterAnotherOnTheCallingThread() {
        Set<Thread> threads = ConcurrentHashMap.newKeySet();
        Function<String, Function<ChatRequest, String>> answer = text -> request -> {
            threads.add(Thread.currentThread());
            return text;
        };
        model.answer(answer.apply(plan(assignment(Specialist.PROFILES, "a"), assignment(Specialist.SECTIONING, "b"),
                        assignment(Specialist.CATALOG, "c"))))
                .answer(answer.apply("1")).answer(answer.apply("2")).answer(answer.apply("3"))
                .answer(answer.apply("123"));

        assertEquals("123", ask("todo").text());
        assertEquals(Set.of(Thread.currentThread()), threads);
    }

    /** A "¿Qué es HEB-260 y dónde se usa?", el modelo real llamó dos veces al catálogo: el doble de tiempo y de texto. */
    @Test
    void severalTasksForOneSpecialistAreASingleOne() {
        model.answer(request -> plan(assignment(Specialist.CATALOG, "Qué es MP"), followUp(Specialist.CATALOG, "Qué es S/A")))
                .answer(ScriptedChatModel::lastMessageText);

        assertEquals("¿Qué son MP y S/A?", ask("¿Qué son MP y S/A?").text());
        assertEquals(2, model.requests().size());
    }

    @Test
    void aSpecialistCanWorkAgainAfterAnother() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "a"), assignment(Specialist.PROFILES, "b"),
                        assignment(Specialist.SECTIONING, "c")))
                .answer(ScriptedChatModel::lastMessageText).answer(ScriptedChatModel::lastMessageText)
                .answer(ScriptedChatModel::lastMessageText).answer(request -> "todo");

        assertEquals(List.of("a", "b", "c"), ask("x").findings().stream().map(Finding::text).toList());
    }

    @Test
    void aQuestionAboutSomethingElseBothersNobody() {
        model.answer(request -> plan());

        TeamAnswer answer = ask("¿Qué tiempo hace?");

        assertEquals(TeamAnswer.OFF_TOPIC, answer.text());
        assertTrue(answer.findings().isEmpty());
        assertNull(answer.warning());
        assertEquals(1, model.requests().size());
    }

    /** El modelo real dijo offTopic y, aun así, mandó buscar el tiempo de Barcelona en el catálogo. */
    @Test
    void offTopicWinsOverTheTasks() {
        model.answer(request -> plan(assignment(Specialist.CATALOG, "¿Qué tiempo hace?"))
                .replace("\"offTopic\": false", "\"offTopic\": true"));

        assertEquals(TeamAnswer.OFF_TOPIC, ask("¿Qué tiempo hace?").text());
        assertEquals(1, model.requests().size());
    }

    // --- Encargos encadenados -----------------------------------------------------------------------

    /**
     * El coordinador escribe los encargos antes de que se averigüe nada. A "¿Qué función tiene MOM-03 y qué quiere
     * decir?", el modelo real le pidió al catálogo "¿Qué quiere decir el código MOM-03?", que no es un código.
     */
    @Test
    void aTaskThatNeedsThePreviousOnesReceivesTheQuestionAndWhatTheyFound() {
        String question = "¿Qué función tiene MOM-03 y qué quiere decir?";
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "¿Qué función tiene MOM-03?"),
                        followUp(Specialist.CATALOG, "¿Qué es el código MOM-03?")))
                .answer(request -> "Tiene LoadB/PP").answer(request -> "LoadB/PP es un seccionador")
                .answer(request -> "unido");

        TeamAnswer answer = ask(question);

        String catalog = ScriptedChatModel.lastMessageText(model.requests().get(2));
        assertTrue(catalog.contains(question), catalog);
        assertTrue(catalog.contains("Tiene LoadB/PP"), catalog);
        assertFalse(catalog.contains("¿Qué es el código MOM-03?"), catalog);
        // Tampoco al redactor: con un encargo equivocado encima, dio por no contestado lo que estaba debajo.
        assertEquals(question, answer.findings().getLast().task());
    }

    /** Y al revés: con un orden fijo de especialistas, perfiles iría siempre delante. */
    @Test
    void profilesCanFollowSectioning() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "¿En qué poste está AUT-01?"),
                        followUp(Specialist.PROFILES, "¿Qué ménsulas tiene ese poste?")))
                .answer(request -> "En 5-1.17").answer(request -> "Tiene 2").answer(request -> "unido");

        ask("¿Qué ménsulas tiene el poste de AUT-01?");

        assertTrue(ScriptedChatModel.lastMessageText(model.requests().get(2)).contains("En 5-1.17"));
    }

    /** El primero no tiene a nadie delante, diga lo que diga el modelo. */
    @Test
    void theFirstTaskHasNothingBeforeIt() {
        model.answer(request -> plan(followUp(Specialist.CATALOG, "Qué es MP"))).answer(request -> "Punto fijo");

        ask("¿Qué es MP?");

        assertEquals("¿Qué es MP?", ScriptedChatModel.lastMessageText(model.requests().get(1)));
    }

    // --- El redactor ----------------------------------------------------------------------------------

    @Test
    void theWriterReceivesTheQuestionAndWhatEveryoneFound() {
        model.answer(request -> plan(assignment(Specialist.PROFILES, "¿Cuántos perfiles?"),
                        assignment(Specialist.CATALOG, "¿Qué es MP?")))
                // Llaves: lo encontrado es un valor, no parte de la plantilla.
                .answer(request -> "Hay {201}").answer(request -> "Punto fijo")
                .answer(request -> "Hay 201, y MP es el punto fijo");

        TeamAnswer answer = ask("¿Cuántos perfiles hay y qué es MP?");

        assertEquals("Hay 201, y MP es el punto fijo", answer.text());
        ChatRequest writer = model.requests().getLast();
        String message = ScriptedChatModel.lastMessageText(writer);
        for (String part : List.of("¿Cuántos perfiles hay y qué es MP?", "¿Cuántos perfiles?", "Hay {201}",
                "¿Qué es MP?", "Punto fijo")) {
            assertTrue(message.contains(part), () -> "falta " + part + " en " + message);
        }
        // Sin herramientas: no puede buscar nada por su cuenta.
        assertTrue(writer.toolSpecifications().isEmpty());
    }

    @Test
    void aSaturatedWriterIsRetriedWithoutAskingTheSpecialistsAgain() {
        model.answer(request -> plan(assignment(Specialist.PROFILES, "a"), assignment(Specialist.CATALOG, "b")))
                .answer(request -> "1").answer(request -> "2")
                .fail(() -> new RateLimitException("uno")).fail(() -> new RateLimitException("dos"))
                .answer(request -> "1 y 2");

        assertEquals("1 y 2", assertTimeout(Duration.ofMillis(900), () -> ask("a y b")).text());
        assertEquals(6, model.requests().size());
    }

    // --- Las preguntas de seguimiento ----------------------------------------------------------------

    private static final String FIRST = "¿Cuántos perfiles tiene la TRACK 1 de EP1?";
    private static final String COMPLETE = "¿Cuántos perfiles tiene la TRACK 2 de EP1?";

    private static String interpretation(boolean dependsOnPrevious, String question) {
        return "{\"dependsOnPrevious\": %s, \"question\": \"%s\"}".formatted(dependsOnPrevious, question);
    }

    /** El plan para una pregunta de perfiles y lo que contesta el especialista. */
    private void theProfileSpecialistAnswers(String text) {
        model.answer(request -> plan(assignment(Specialist.PROFILES, questionIn(request))))
                .answer(request -> text);
    }

    /** Lo que recibe el coordinador: detrás de la pregunta, la extensión le explica qué JSON tiene que devolver. */
    private static String questionIn(ChatRequest coordinator) {
        return ScriptedChatModel.lastMessageText(coordinator).lines().findFirst().orElseThrow();
    }

    /** Hace la primera pregunta de Ana y deja el modelo listo para la siguiente. Devuelve la conversación. */
    private String afterTheFirstQuestion() {
        theProfileSpecialistAnswers("Tiene 200");
        String conversation = team.ask("ana", null, FIRST).conversation();
        model.reset();
        return conversation;
    }

    @Test
    void aFollowUpIsCompletedWithWhatWasSaid() {
        String conversation = afterTheFirstQuestion();
        model.answer(request -> interpretation(true, COMPLETE));
        theProfileSpecialistAnswers("Tiene 201");

        TeamReply reply = team.ask("ana", conversation, "¿y en TRACK 2?");

        assertEquals(conversation, reply.conversation());
        assertEquals("Tiene 201", reply.answer().text());
        // Se le dice al usuario qué se ha entendido.
        assertEquals(COMPLETE, reply.answer().question());
        String interpreter = ScriptedChatModel.lastMessageText(model.requests().getFirst());
        for (String part : List.of(FIRST, "Tiene 200", "¿y en TRACK 2?")) {
            assertTrue(interpreter.contains(part), () -> "falta " + part + " en " + interpreter);
        }
        // Los demás no saben que hay una conversación.
        for (ChatRequest request : model.requests().subList(1, 3)) {
            assertEquals(COMPLETE, questionIn(request));
            assertFalse(request.messages().toString().contains(FIRST));
        }
    }

    /** Al copiar una pregunta, un modelo la cambia. Si se entiende sola, la suya no se usa. */
    @Test
    void aQuestionThatStandsAloneIsNotRewritten() {
        String conversation = afterTheFirstQuestion();
        model.answer(request -> interpretation(false, "¿Cuántos vanos pasan de 60 m?"));
        theProfileSpecialistAnswers("Dos");

        TeamAnswer answer = team.ask("ana", conversation, "¿Qué vanos pasan de 60 m?").answer();

        assertEquals("¿Qué vanos pasan de 60 m?", answer.question());
        assertEquals("¿Qué vanos pasan de 60 m?", ScriptedChatModel.lastMessageText(model.requests().getLast()));
    }

    /** "¿y en EP2?" detrás de "¿y en TRACK 2?" no se entiende: se recuerda la pregunta ya completa. */
    @Test
    void whatIsRememberedIsTheCompletedQuestion() {
        String conversation = afterTheFirstQuestion();
        model.answer(request -> interpretation(true, COMPLETE));
        theProfileSpecialistAnswers("Tiene 201");
        team.ask("ana", conversation, "¿y en TRACK 2?");
        model.reset();
        model.answer(request -> interpretation(true, "¿Cuántos perfiles tiene la TRACK 2 de EP2?"));
        theProfileSpecialistAnswers("Tiene 50");

        team.ask("ana", conversation, "¿y en EP2?");

        String interpreter = ScriptedChatModel.lastMessageText(model.requests().getFirst());
        assertTrue(interpreter.contains(COMPLETE), interpreter);
        assertFalse(interpreter.contains("¿y en TRACK 2?"), interpreter);
        assertFalse(interpreter.contains(FIRST), interpreter);
    }

    @Test
    void aConversationIsOnlyForItsUser() {
        String conversation = afterTheFirstQuestion();
        theProfileSpecialistAnswers("nada");

        TeamReply reply = team.ask("bob", conversation, "¿y en TRACK 2?");

        assertEquals("¿y en TRACK 2?", reply.answer().question());
        assertEquals(2, model.requests().size());
        assertTrue(model.requests().stream().noneMatch(r -> r.messages().toString().contains("Tiene 200")));

        team.forget("bob", conversation);
        model.reset();
        model.answer(request -> interpretation(true, COMPLETE));
        theProfileSpecialistAnswers("Tiene 201");
        assertEquals(COMPLETE, team.ask("ana", conversation, "¿y en TRACK 2?").answer().question());

        team.forget("ana", conversation);
        model.reset();
        theProfileSpecialistAnswers("Tiene 201");
        assertEquals(FIRST, team.ask("ana", conversation, FIRST).answer().question());
        assertEquals(2, model.requests().size());
    }

    @Test
    void whatIsNotAboutTheDataIsNotRemembered() {
        model.answer(request -> plan());
        String conversation = team.ask("ana", null, "Hola").conversation();
        theProfileSpecialistAnswers("Tiene 200");

        team.ask("ana", conversation, FIRST);

        // Plan, plan y especialista: nadie ha tenido que interpretar nada.
        assertEquals(3, model.requests().size());
    }

    /** Un número que nadie ha dicho cambia la pregunta, y la respuesta parecería buena. */
    @ParameterizedTest
    @ValueSource(strings = {"{\"dependsOnPrevious\": true, \"question\": \"¿Cuántos perfiles tiene la TRACK 2 de EP7?\"}",
            // El modelo real la devuelve a medias, o se deja el paquete.
            "{\"dependsOnPrevious\": true, \"question\": \"¿Y en la TRACK 2 de EP1?\"}",
            "{\"dependsOnPrevious\": true, \"question\": \"¿Cuántos perfiles tiene la TRACK 2?\"}",
            "{\"dependsOnPrevious\": true, \"question\": \"¿Cuántos perfiles tiene esa vía de EP1?\"}",
            "{\"dependsOnPrevious\": true, \"question\": \" \"}", "{\"dependsOnPrevious\": true}", "{}", "¿Qué?"})
    void aBadInterpretationIsAskedAgain(String bad) {
        String conversation = afterTheFirstQuestion();
        model.answer(request -> bad).answer(request -> interpretation(true, COMPLETE));
        theProfileSpecialistAnswers("Tiene 201");

        assertEquals(COMPLETE, team.ask("ana", conversation, "¿y en la 2?").answer().question());
    }

    /** Es el cambio que más hace el modelo real. La respuesta sería una cifra, y se pedía la lista. */
    @Test
    void askingWhichIsNotAskingHowMany() {
        theProfileSpecialistAnswers("Dos");
        String conversation = team.ask("ana", null, "¿Qué vanos pasan de 60 m en EP1?").conversation();
        model.reset();
        model.answer(request -> interpretation(true, "¿Cuántos vanos pasan de 60 m en la TRACK 2 de EP1?"))
                .answer(request -> interpretation(true, "¿Qué vanos pasan de 60 m en la TRACK 2 de EP1?"));
        theProfileSpecialistAnswers("Uno");

        assertEquals("¿Qué vanos pasan de 60 m en la TRACK 2 de EP1?",
                team.ask("ana", conversation, "¿y en TRACK 2?").answer().question());
    }

    /** Nadie ha escrito un 2, y en la segunda no hay que echar de menos el paquete. */
    @ParameterizedTest
    @CsvSource({"¿y en la dos?, ¿Cuántos perfiles tiene la TRACK 2 de EP1?",
            "¿y en todos los paquetes?, ¿Cuántos perfiles hay en todos los paquetes?",
            "¿y el número de ménsulas?, ¿Cuántas ménsulas tiene la TRACK 1 de EP1?",
            "¿y en total?, ¿Cuántos perfiles hay en total?",
            // Un código significa lo mismo en todos.
            "¿y qué significa?, ¿Qué significa MP?"})
    void aGoodInterpretationIsTakenAsItIs(String asked, String complete) {
        String conversation = afterTheFirstQuestion();
        model.answer(request -> interpretation(true, complete))
                .answer(request -> plan(assignment(Specialist.CATALOG, questionIn(request)))).answer(request -> "x");

        assertEquals(complete, team.ask("ana", conversation, asked).answer().question());
        assertEquals(3, model.requests().size());
    }

    /** A "hola", el modelo real repetía la pregunta anterior, y con "gracias" acababa en una excepción. */
    @ParameterizedTest
    @ValueSource(strings = {"gracias", "¡Muchas gracias!", "Hola", "vale, gracias", "Buenos días."})
    void aCourtesyIsNotAFollowUp(String courtesy) {
        String conversation = afterTheFirstQuestion();
        model.answer(request -> plan());

        TeamAnswer answer = team.ask("ana", conversation, courtesy).answer();

        assertEquals(TeamAnswer.OFF_TOPIC, answer.text());
        assertEquals(courtesy, questionIn(model.requests().getFirst()));
        assertEquals(1, model.requests().size());
    }

    @Test
    void aSaturatedInterpreterIsRetried() {
        String conversation = afterTheFirstQuestion();
        model.fail(() -> new RateLimitException("uno")).fail(() -> new RateLimitException("dos"))
                .answer(request -> interpretation(true, COMPLETE));
        theProfileSpecialistAnswers("Tiene 201");

        assertEquals("Tiene 201", assertTimeout(Duration.ofMillis(900),
                () -> team.ask("ana", conversation, "¿y en TRACK 2?")).answer().text());
    }

    // --- El verificador -----------------------------------------------------------------------------

    /** El plan, la herramienta (en EP1 hay 2 seccionadores) y lo que cuenta de ella el especialista. */
    private void theSpecialistSays(String text) {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "x")))
                .callTool("countDisconnectors", "{\"by\": \"EP\", \"ep\": \"EP1\"}").answer(request -> text);
    }

    @Test
    void anAnswerThatComesFromTheDataIsNotTouched() {
        theSpecialistSays("En EP1 hay 2");

        assertNull(ask("¿Cuántos seccionadores hay?").warning());
        assertEquals(3, model.requests().size());
    }

    @Test
    void anInventedFigureIsCorrectedWithTheData() {
        theSpecialistSays("En EP1 hay 7");
        model.answer(request -> "En EP1 hay 2");

        TeamAnswer answer = ask("¿Cuántos seccionadores hay?");

        assertEquals("En EP1 hay 2", answer.text());
        assertNull(answer.warning());
        ChatRequest corrector = model.requests().getLast();
        String message = ScriptedChatModel.lastMessageText(corrector);
        for (String part : List.of("¿Cuántos seccionadores hay?", "En EP1 hay 7", "- 7\n", "\"total\" : 2")) {
            assertTrue(message.contains(part), () -> "falta " + part + " en " + message);
        }
        assertTrue(corrector.toolSpecifications().isEmpty());
    }

    /** Dos intentos, y después se dice. Una respuesta dudosa sin aviso es peor que ninguna. */
    @Test
    void whatCannotBeCorrectedIsWarnedAbout() {
        theSpecialistSays("En EP1 hay 7");
        model.answer(request -> "En EP1 hay 8").answer(request -> "En EP1 hay 9");

        TeamAnswer answer = ask("¿Cuántos seccionadores hay?");

        assertEquals("En EP1 hay 9", answer.text());
        assertTrue(answer.warning().contains("9"), answer.warning());
        assertEquals(5, model.requests().size());
    }

    /** Se compara con lo que devolvió la herramienta: el error del especialista ya está en lo que lee el redactor. */
    @Test
    void theWriterIsCheckedAgainstTheDataNotAgainstTheFindings() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "a"), assignment(Specialist.PROFILES, "b")))
                .callTool("countDisconnectors", "{\"by\": \"EP\", \"ep\": \"EP1\"}").answer(request -> "Hay 7")
                .callTool("countProfiles", "{\"by\": \"EP\", \"ep\": \"EP1\"}").answer(ScriptedChatModel::lastMessageText)
                .answer(request -> "Hay 7").answer(request -> "Hay 2");

        assertEquals("Hay 2", ask("a y b").text());
    }

    /** Sin datos con los que comparar no hay nada que corregir, solo que avisar. */
    @Test
    void anAnswerWithoutLookingAnythingUpIsWarnedAbout() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "x"))).answer(request -> "No hay ninguno");

        TeamAnswer answer = ask("¿Cuántos seccionadores hay?");

        assertEquals("No hay ninguno", answer.text());
        assertTrue(answer.warning().contains("ninguna consulta"), answer.warning());
        assertEquals(2, model.requests().size());
    }

    /** Lo redacta el redactor. El corrector, con el modelo real, lo copiaba otra vez: 276 segundos para nada. */
    @Test
    void whatAToolReturnedIsWrittenIntoAnAnswer() {
        theSpecialistRepeatsWhatTheToolSays();
        model.answer(request -> "Hay 2");

        TeamAnswer answer = ask("¿Cuántos seccionadores hay?");

        assertEquals("Hay 2", answer.text());
        assertNull(answer.warning());
    }

    @Test
    void whatNobodyWritesIsWarnedAbout() {
        theSpecialistRepeatsWhatTheToolSays();
        model.answer(request -> "{ \"total\" : 2 }");

        assertTrue(ask("¿Cuántos seccionadores hay?").warning().contains("sin redactar"));
        assertEquals(4, model.requests().size());
    }

    private void theSpecialistRepeatsWhatTheToolSays() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "x")))
                .callTool("countDisconnectors", "{\"by\": \"EP\", \"ep\": \"EP1\"}")
                .answer(ScriptedChatModel::lastMessageText);
    }

    @Test
    void aSaturatedCorrectorIsRetried() {
        theSpecialistSays("Hay 7");
        model.fail(() -> new RateLimitException("uno")).fail(() -> new RateLimitException("dos")).answer(request -> "Hay 2");

        assertEquals("Hay 2", assertTimeout(Duration.ofMillis(900), () -> ask("¿Cuántos hay?")).text());
    }

    // --- El plan ------------------------------------------------------------------------------------

    /** Con algo opcional en el esquema, el modelo real contestó {@code {}} a una pregunta buena. */
    @Test
    void theSchemaLeavesNothingOptional() {
        assertEquals(List.of("offTopic", "tasks"), planSchema().required());
        assertEquals(List.of("specialist", "task", "usesPrevious"), taskSchema().required());
    }

    /**
     * Un modelo decide cada campo con lo que ya ha escrito, y Ollama los hace escribir por orden alfabético. Con
     * otro nombre, {@code usesPrevious} se decidiría antes de que haya encargo.
     */
    @Test
    void theFieldsAreWrittenInTheOrderTheyAreDeclared() {
        for (JsonObjectSchema schema : List.of(planSchema(), taskSchema(), schema(Interpretation.class))) {
            List<String> declared = List.copyOf(schema.properties().keySet());
            assertEquals(declared.stream().sorted().toList(), declared);
        }
    }

    private static JsonObjectSchema schema(Class<?> type) {
        return (JsonObjectSchema) JsonSchemas.jsonSchemaFrom(type).orElseThrow().rootElement();
    }

    private static JsonObjectSchema planSchema() {
        return schema(Plan.class);
    }

    private static JsonObjectSchema taskSchema() {
        return (JsonObjectSchema) ((JsonArraySchema) planSchema().properties().get("tasks")).items();
    }

    // --- El plan no vale --------------------------------------------------------------------------

    @ParameterizedTest
    @ValueSource(strings = {"Hay SECRETO postes", "", "{}", "{\"offTopic\": false, \"tasks\": []}", "{\"tasks\": [{\"specialist\": \"POSTES\", \"task\": \"x\"}]}",
            "{\"tasks\": [{\"specialist\": \"CATALOG\", \"task\": \" \"}]}", "{\"tasks\": [{\"task\": \"x\"}]}"})
    void aBadPlanIsAskedAgain(String bad) {
        model.answer(request -> bad)
                .answer(request -> plan(assignment(Specialist.CATALOG, "Qué es MP")))
                .answer(request -> "Punto fijo");

        assertEquals("Punto fijo", ask("¿Qué es MP?").text());
        // Al repetir, el modelo sigue teniendo la pregunta.
        assertTrue(model.requests().get(1).messages().toString().contains("¿Qué es MP?"));
    }

    /** Añadir o quitar un paquete cambia la respuesta sin que se note. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "¿Qué cimentaciones hay?        | ¿Qué cimentaciones hay en EP6?       | false",
            "¿Qué cimentaciones hay en EP6? | ¿Qué cimentaciones hay?              | false",
            "Compara EP6 con EP7            | ¿Cuántos perfiles hay en EP6?        | false",
            "¿Cuántas vías tiene EP11A?     | ¿Cuántas vías tiene EP11B?           | false",
            "¿Cuántas vías tiene ep 11a?    | ¿Cuántas vías tiene EP11A?           | true",
            "Vías de los EP 4, 5 y 6        | ¿Cuántas vías tienen EP4, EP5 y EP6? | true"})
    void thePackagesOfTheTasksAreTheOnesInTheQuestion(String question, String task, boolean valid) {
        model.answer(request -> plan(assignment(Specialist.PROFILES, task)))
                .answer(request -> valid ? "de los especialistas" : plan(assignment(Specialist.PROFILES, question)))
                .answer(request -> "de los especialistas");

        assertEquals("de los especialistas", ask(question).text());
        assertEquals(valid ? 2 : 3, model.requests().size());
    }

    /** Un plan sin fin: el bucle se cortaría a medias, y la respuesta parecería completa. */
    @Test
    void aPlanWithTooManyTasksIsAskedAgain() {
        model.answer(request -> plan(tasks(Plan.MAX_TASKS + 1)))
                .answer(request -> plan(assignment(Specialist.CATALOG, "Qué es MP"))).answer(request -> "Punto fijo");

        assertEquals("Punto fijo", ask("¿Qué es MP?").text());
    }

    @Test
    void theLongestPlanIsDoneToTheEnd() {
        model.answer(request -> plan(tasks(Plan.MAX_TASKS)));
        for (int i = 0; i < Plan.MAX_TASKS; i++) {
            model.answer(request -> "Punto fijo");
        }
        model.answer(request -> "unido");

        assertEquals(Plan.MAX_TASKS, ask("¿Qué es MP?").findings().size());
    }

    private static String[] tasks(int count) {
        return IntStream.range(0, count)
                .mapToObj(i -> assignment(i % 2 == 0 ? Specialist.CATALOG : Specialist.PROFILES, "Qué es MP"))
                .toArray(String[]::new);
    }

    /** El modelo real cambió "qué significa la función" por "qué función tienen", que es otra pregunta. */
    @ParameterizedTest
    @ValueSource(strings = {"¿Qué significa la función de AUT-01?", "que quiere decir la función de AUT-01",
            "Dime el significado de la función de AUT-01"})
    void whatSomethingMeansIsAlwaysForTheCatalog(String question) {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "¿Qué función tiene AUT-01?")))
                .answer(request -> plan(assignment(Specialist.SECTIONING, "¿Qué función tiene AUT-01?"),
                        followUp(Specialist.CATALOG, "¿Qué significa esa función?")))
                .answer(request -> "ED/T").answer(request -> "Puesta a tierra").answer(request -> "unido");

        assertEquals("unido", ask(question).text());
    }

    /** Con un "no añadas ninguno" a secas, el modelo real volvió a inventárselos. */
    @Test
    void theModelIsToldWhichPackagesItInvented() {
        model.answer(request -> plan(assignment(Specialist.PROFILES, "¿Dónde se usa HEB-260 en EP6 y ep 11A?")))
                .answer(request -> plan(assignment(Specialist.PROFILES, "¿Dónde se usa HEB-260?")))
                .answer(request -> "En todos");

        ask("¿Dónde se usa HEB-260?");

        String again = ScriptedChatModel.lastMessageText(model.requests().get(1));
        assertTrue(again.contains("EP11A, EP6"), again);
    }

    /** Lo que ha escrito el modelo no sale en ninguna excepción: acabaría en el log y en la traza. */
    @Test
    void aPlanThatIsNeverValidFailsWithoutQuotingIt() {
        for (int i = 0; i < 5; i++) {
            model.answer(request -> "Hay SECRETO postes");
        }

        QuestionNotUnderstoodException error = assertThrows(QuestionNotUnderstoodException.class,
                () -> ask("x"));

        Throwable root = error;
        while (root.getCause() != null) {
            assertFalse(String.valueOf(root.getMessage()).contains("SECRETO"));
            root = root.getCause();
        }
        assertFalse(String.valueOf(root.getMessage()).contains("SECRETO"));
        assertEquals(OutputGuardrailException.class, root.getClass());
        assertEquals(2, model.requests().size());
    }

    /** El tiempo comprueba la clave de application.yml, como en {@link SpecialistsTest}. */
    @Test
    void aSaturatedModelIsRetried() {
        model.fail(() -> new RateLimitException("uno")).fail(() -> new RateLimitException("dos")).answer(request -> plan());

        assertTrue(assertTimeout(Duration.ofMillis(900), () -> ask("hola")).findings().isEmpty());
        assertEquals(3, model.requests().size());
    }

    // --- Lo que falla a medias ----------------------------------------------------------------------

    /** Pasar del límite de rondas es una excepción de la extensión. */
    private void aSpecialistThatNeverStops() {
        for (int i = 0; i <= Specialist.MAX_ROUNDS; i++) {
            model.callTool("countDisconnectors", "{\"by\": \"EP\", \"ep\": \"EP1\"}");
        }
    }

    @Test
    void aSpecialistThatFailsDoesNotLoseWhatTheOthersFound() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "a"), assignment(Specialist.PROFILES, "b")));
        aSpecialistThatNeverStops();
        model.callTool("countProfiles", "{\"by\": \"EP\", \"ep\": \"EP1\"}")
                .answer(ScriptedChatModel::lastMessageText).answer(request -> "Lo de b. Lo de a no se sabe");

        TeamAnswer answer = ask("a y b");

        assertEquals("Lo de b. Lo de a no se sabe", answer.text());
        assertEquals(Finding.NOTHING, answer.findings().getFirst().text());
        assertTrue(answer.warning().contains("sin averiguar"), answer.warning());
    }

    @Test
    void whenTheOnlySpecialistFailsItIsSaid() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "a")));
        aSpecialistThatNeverStops();

        TeamAnswer answer = ask("a");

        assertEquals(Finding.NOTHING, answer.text());
        assertTrue(answer.warning().contains("sin averiguar"), answer.warning());
        assertFalse(answer.warning().contains("ninguna consulta"), answer.warning());
    }

    /** El límite va en la anotación de cada especialista: uno que no la lleve tendría el de la extensión, 10. */
    @ParameterizedTest
    @CsvSource(delimiter = ';', value = {"PROFILES; countProfiles; {\"by\": \"EP\"}",
            "SECTIONING; countDisconnectors; {\"by\": \"EP\"}", "CATALOG; lookupCode; {\"text\": \"x\"}"})
    void everySpecialistStopsAfterTheSameRounds(Specialist specialist, String tool, String arguments) {
        model.answer(request -> plan(assignment(specialist, "a")));
        for (int i = 0; i < 15; i++) {
            model.callTool(tool, arguments);
        }

        assertEquals(Finding.NOTHING, ask("a").text());
        // El coordinador, las rondas y la respuesta que ya no se atiende.
        assertEquals(1 + Specialist.MAX_ROUNDS + 1, model.requests().size());
    }

    /** Sin modelo no hay respuesta a medias que valga: los demás tampoco podrán. */
    @Test
    void aSpecialistWithoutAModelIsNotAHalfAnswer() {
        model.answer(request -> plan(assignment(Specialist.SECTIONING, "a"), assignment(Specialist.PROFILES, "b")))
                .fail(() -> new ModelNotFoundException("model not found"));

        assertThrows(AssistantUnavailableException.class, () -> ask("a y b"));
    }

    /** La respuesta ya está escrita: vale más con su aviso que perderla. Y no se vuelve a llamar a quien no contesta. */
    @Test
    void whenTheCorrectorFailsTheAnswerIsNotLost() {
        theSpecialistSays("En EP1 hay 7");
        model.fail(() -> new ModelNotFoundException("model not found"));

        TeamAnswer answer = ask("¿Cuántos seccionadores hay?");

        assertEquals("En EP1 hay 7", answer.text());
        assertTrue(answer.warning().contains("7"), answer.warning());
        assertEquals(4, model.requests().size());
    }

    /** {@link TeamWorkflow} sabe quién ha fallado por el nombre del agente. */
    @Test
    void everySpecialistIsNamedAfterItsKind() {
        Set<String> names = Stream.of(ProfileSpecialist.class, SectioningSpecialist.class, CatalogSpecialist.class)
                .flatMap(type -> Stream.of(type.getMethods())).map(method -> method.getAnnotation(Agent.class))
                .filter(Objects::nonNull).map(Agent::name).collect(Collectors.toSet());

        assertEquals(Stream.of(Specialist.values()).map(Enum::name).collect(Collectors.toSet()), names);
    }

    // --- Dos preguntas a la vez ---------------------------------------------------------------------

    /** Sin pasar por {@link TeamGate}, que con un modelo en local solo deja una. Con {@code MTO_AI_*} puede haber más. */
    @Test
    void twoQuestionsAtOnceDoNotMix() throws Exception {
        CyclicBarrier together = new CyclicBarrier(2);
        for (int i = 0; i < 4; i++) {
            model.answer(request -> {
                await(together);
                String all = request.messages().toString();
                String ep = all.contains("PREGUNTA-A") ? "PREGUNTA-A" : "PREGUNTA-B";
                return all.contains("Eres el coordinador") ? plan(assignment(Specialist.PROFILES, ep)) : "de " + ep;
            });
        }
        try (ExecutorService users = Executors.newFixedThreadPool(2)) {
            Future<TeamAnswer> a = users.submit(() -> workflow.run("PREGUNTA-A", Turn.NONE));
            Future<TeamAnswer> b = users.submit(() -> workflow.run("PREGUNTA-B", Turn.NONE));

            assertEquals("de PREGUNTA-A", a.get().text());
            assertEquals("de PREGUNTA-B", b.get().text());
        }
    }

    private static void await(CyclicBarrier barrier) {
        try {
            barrier.await(10, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("La otra pregunta no ha llegado", e);
        }
    }
}
