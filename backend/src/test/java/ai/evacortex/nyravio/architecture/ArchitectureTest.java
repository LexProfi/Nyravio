/*
 * Nyravio — Open-Source AI Workspace
 *
 * Copyright (c) 2026 Aleksandr Listopad.
 * Developed by EvaCortex Lab.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * You may not use this file except in compliance with the License.
 * You may obtain a copy of the License at:
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package ai.evacortex.nyravio.architecture;

import com.sun.source.tree.ClassTree;
import com.sun.source.tree.IdentifierTree;
import com.sun.source.tree.ImportTree;
import com.sun.source.tree.MemberSelectTree;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreePathScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.stereotype.Controller;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class ArchitectureTest {
    private static final String ROOT = "ai.evacortex.nyravio.";
    private static final Map<String, Set<String>> FORBIDDEN = Map.of(
            "upload", Set.of("corpus"),
            "project", Set.of("chat", "corpus", "memory", "lifecycle"),
            "chat", Set.of("corpus", "llm"),
            "identity", Set.of("admin", "event", "account", "permission", "preferences", "startup", "upload"),
            "llm", Set.of("context", "task", "tool", "toolserver", "prompt"));

    @Test
    void productionDependenciesRespectBoundaries() throws IOException {
        assertEquals(Set.of(), violations(Path.of("src/main/java")));
    }

    @Test
    void detectsConstantsQualifiedTypesAndControllerReferences(@TempDir Path sources) throws IOException {
        Files.writeString(sources.resolve("Keys.java"),
                "package ai.evacortex.nyravio.admin; public interface Keys { String VALUE = \"a\"; }");
        Files.writeString(sources.resolve("Event.java"),
                "package ai.evacortex.nyravio.event; public class Event {}");
        Files.writeString(sources.resolve("Subject.java"), """
                package ai.evacortex.nyravio.identity.nested;
                import static ai.evacortex.nyravio.admin.Keys.VALUE;
                class Subject {
                    static final String KEY = VALUE;
                    ai.evacortex.nyravio.event.Event event;
                }
                """);
        Files.writeString(sources.resolve("Chunk.java"),
                "package ai.evacortex.nyravio.corpus; public class Chunk { public static class Mapping {} }");
        Files.writeString(sources.resolve("Recovery.java"), """
                package ai.evacortex.nyravio.chat;
                class Recovery { ai.evacortex.nyravio.llm.History history; }
                class Message { ai.evacortex.nyravio.corpus.Chunk.Mapping mapping; }
                """);
        Files.writeString(sources.resolve("History.java"),
                "package ai.evacortex.nyravio.llm; public class History {}");
        Files.writeString(sources.resolve("Job.java"),
                "package ai.evacortex.nyravio.task; public class Job {}");
        Files.writeString(sources.resolve("Port.java"),
                "package ai.evacortex.nyravio.toolserver; public interface Port {}");
        Files.writeString(sources.resolve("Client.java"), """
                package ai.evacortex.nyravio.llm;
                import ai.evacortex.nyravio.task.*;
                import ai.evacortex.nyravio.toolserver.Port;
                class Client implements Port {
                    Job job;
                    Endpoint.Response response;
                    ai.evacortex.nyravio.corpus.CitationEndpoint citation;
                }
                @org.springframework.web.bind.annotation.RestController
                class Endpoint { record Response() {} }
                """);
        Files.writeString(sources.resolve("CitationEndpoint.java"), """
                package ai.evacortex.nyravio.corpus;
                @org.springframework.web.bind.annotation.RestController
                public class CitationEndpoint {
                    public static final String PATH = "/citation";
                    public record Locator() {}
                }
                class Search { CitationEndpoint.Locator locator; }
                """);
        Files.writeString(sources.resolve("Evidence.java"), """
                package ai.evacortex.nyravio.llm;
                import static ai.evacortex.nyravio.corpus.CitationEndpoint.PATH;
                class Evidence {
                    String path = PATH;
                }
                """);
        assertEquals(Set.of(
                "chat.Message -> corpus.Chunk",
                "chat.Recovery -> llm.History",
                "identity.nested imports static admin.Keys.VALUE",
                "llm imports task.*",
                "llm imports toolserver.Port",
                "identity.nested.Subject -> admin.Keys",
                "identity.nested.Subject -> event.Event",
                "llm.Client -> task.Job",
                "llm.Client -> toolserver.Port",
                "llm.Client -> corpus.CitationEndpoint",
                "llm.Evidence -> corpus.CitationEndpoint",
                "corpus.Search -> corpus.CitationEndpoint",
                "llm.Client -> llm.Endpoint"
        ), violations(sources));
    }

    @ParameterizedTest
    @ValueSource(strings = {"context", "tool", "prompt"})
    void detectsStageImportsAndQualifiedReferencesInLlm(String component, @TempDir Path sources) throws IOException {
        Files.writeString(sources.resolve("Assembler.java"), """
                package ai.evacortex.nyravio.%1$s;
                public class Assembler {
                    public static final String KEY = "window";
                    public record Budget() {}
                }
                """.formatted(component));
        Files.writeString(sources.resolve("Dispatch.java"), """
                package ai.evacortex.nyravio.llm;
                import ai.evacortex.nyravio.%1$s.Assembler.Budget;
                import static ai.evacortex.nyravio.%1$s.Assembler.KEY;
                class Dispatch { Budget budget; }
                class Input { String key = KEY; }
                class Qualified { ai.evacortex.nyravio.%1$s.Assembler.Budget budget; }
                """.formatted(component));
        assertEquals(Set.of(
                "llm imports " + component + ".Assembler.Budget",
                "llm imports static " + component + ".Assembler.KEY",
                "llm.Dispatch -> " + component + ".Assembler",
                "llm.Input -> " + component + ".Assembler",
                "llm.Qualified -> " + component + ".Assembler"
        ), violations(sources));
    }

    @Test
    void identityCannotCoordinateAccountDependencies(@TempDir Path sources) throws IOException {
        assertForbiddenDependencies(sources, "identity", List.of("account", "permission", "preferences", "startup", "upload"));
    }

    @Test
    void projectCannotDependOnCleanupImplementations(@TempDir Path sources) throws IOException {
        assertForbiddenDependencies(sources, "project", List.of("chat", "corpus", "memory", "lifecycle"));
    }

    @Test
    void uploadCannotDependOnCorpus(@TempDir Path sources) throws IOException {
        assertForbiddenDependencies(sources, "upload", List.of("corpus"));
    }

    private void assertForbiddenDependencies(Path sources, String source, List<String> dependencies) throws IOException {
        Set<String> expected = new TreeSet<>();
        StringBuilder fields = new StringBuilder();
        for (String owner : dependencies) {
            Path directory = Files.createDirectory(sources.resolve(owner));
            Files.writeString(directory.resolve("Dependency.java"),
                    "package " + ROOT + owner + "; public class Dependency {}");
            fields.append(ROOT).append(owner).append(".Dependency ").append(owner).append(";\n");
            expected.add(source + ".Operation -> " + owner + ".Dependency");
        }
        Files.writeString(sources.resolve("Operation.java"),
                "package " + ROOT + source + "; class Operation { " + fields + " }");
        assertEquals(expected, violations(sources));
    }

    @Test
    void detectsRepositoryTypesAndTransactionsInTransportControllers(@TempDir Path sources) throws IOException {
        Files.writeString(sources.resolve("Endpoints.java"), """
                package ai.evacortex.nyravio.identity;
                import org.springframework.transaction.annotation.Transactional;
                interface Accounts extends org.springframework.data.repository.Repository<String, String> {}
                @org.springframework.stereotype.Repository class Ledger {}
                class SessionRepository {}
                @org.springframework.web.bind.annotation.RestController
                class Login {
                    Operations service;
                    private Accounts accounts;
                    @Transactional void login() {}
                }
                @Transactional class Operations {}
                @org.springframework.stereotype.Controller
                @Transactional
                class Pages {
                    Ledger ledger;
                    org.springframework.transaction.support.TransactionTemplate transactions;
                }
                @org.springframework.stereotype.Controller @interface Endpoint {}
                @Transactional @interface Atomic {}
                @Endpoint class Reports {
                    SessionRepository sessions;
                    @Atomic void generate() {}
                }
                @org.springframework.stereotype.Service class Client { Reports reports; }
                """);
        assertEquals(Set.of(
                "identity.Pages -> identity.Ledger",
                "identity.Pages -> org.springframework.transaction.annotation.Transactional",
                "identity.Pages -> org.springframework.transaction.support.TransactionTemplate",
                "identity.Login -> identity.Accounts",
                "identity.Login -> org.springframework.transaction.annotation.Transactional",
                "identity.Reports -> identity.SessionRepository",
                "identity.Reports -> identity.Atomic",
                "identity.Client -> identity.Reports"
        ), violations(sources));
    }

    // Resolve symbols before bytecode generation, including statically imported constants.
    private static Set<String> violations(Path sources) throws IOException {
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var paths = Files.walk(sources);
             var files = compiler.getStandardFileManager(diagnostics, null, null)) {
            var inputs = paths.filter(p -> p.toString().endsWith(".java")).toList();
            assertFalse(inputs.isEmpty());
            var options = List.of("-proc:none", "-classpath",
                    System.getProperty("nyravio.mainClasspath", System.getProperty("java.class.path")));
            var task = (JavacTask) compiler.getTask(null, files, diagnostics, options, null,
                    files.getJavaFileObjectsFromPaths(inputs));
            var units = task.parse();
            task.analyze();
            assertEquals(List.of(), diagnostics.getDiagnostics().stream()
                    .filter(d -> d.getKind() == Diagnostic.Kind.ERROR).toList());
            var scanner = new DependencyScanner(task);
            for (var unit : units) scanner.scan(unit, null);
            return scanner.violations;
        }
    }

    private static final class DependencyScanner extends TreePathScanner<Void, TypeElement> {
        private final Set<String> violations = new TreeSet<>();
        private final Trees trees;

        private final Types types;
        private final TypeMirror repository;
        private final Map<TypeElement, Set<String>> annotations = new HashMap<>();

        DependencyScanner(JavacTask task) {
            trees = Trees.instance(task);
            types = task.getTypes();
            repository = types.erasure(task.getElements()
                    .getTypeElement("org.springframework.data.repository.Repository").asType());
        }

        // Imports have no enclosing class and may be unused or wildcard imports.
        @Override
        public Void visitImport(ImportTree node, TypeElement source) {
            String from = getCurrentPath().getCompilationUnit().getPackageName().toString();
            String to = node.getQualifiedIdentifier().toString();
            if (from.startsWith(ROOT) && to.startsWith(ROOT)) {
                from = from.substring(ROOT.length());
                to = to.substring(ROOT.length());
                if (forbidden(from, to)) {
                    violations.add(from + " imports " + (node.isStatic() ? "static " : "") + to);
                }
            }
            return null;
        }

        @Override
        public Void visitClass(ClassTree node, TypeElement source) {
            var current = (TypeElement) trees.getElement(getCurrentPath());
            if (source == null || isController(current)) source = current;
            return super.visitClass(node, source);
        }

        @Override
        public Void visitIdentifier(IdentifierTree node, TypeElement source) {
            check(source);
            return null;
        }

        @Override
        public Void visitMemberSelect(MemberSelectTree node, TypeElement source) {
            check(source);
            return super.visitMemberSelect(node, source);
        }

        private void check(TypeElement source) {
            if (source == null) return;
            Element element = trees.getElement(getCurrentPath());
            if (element == null) return;
            if (!(element instanceof TypeElement)) element = element.getEnclosingElement();
            if (!(element instanceof TypeElement target)) return;
            String from = source.getQualifiedName().toString();
            if (!from.startsWith(ROOT)) return;
            from = from.substring(ROOT.length());
            if (isController(source) && ownsPersistence(target)) {
                String name = target.getQualifiedName().toString();
                violations.add(from + " -> " + (name.startsWith(ROOT) ? name.substring(ROOT.length()) : name));
            }
            while (!isController(target) && target.getEnclosingElement() instanceof TypeElement outer) target = outer;
            if (source.equals(target) || !target.getQualifiedName().toString().startsWith(ROOT)) return;
            String to = target.getQualifiedName().toString().substring(ROOT.length());
            if (forbidden(from, to)
                    || isController(target) && !isController(source)) {
                violations.add(from + " -> " + to);
            }
        }

        private boolean ownsPersistence(TypeElement target) {
            String name = target.getQualifiedName().toString();
            return name.startsWith("org.springframework.transaction.")
                    || name.startsWith("jakarta.transaction.")
                    || name.endsWith("Repository")
                    || name.equals("jakarta.persistence.EntityTransaction")
                    || name.equals("org.hibernate.Transaction")
                    || annotationsOf(target).contains("org.springframework.stereotype.Repository")
                    || annotationsOf(target).contains("org.springframework.data.repository.RepositoryDefinition")
                    || isTransactionAnnotation(target)
                    || types.isSubtype(types.erasure(target.asType()), repository);
        }

        private boolean isTransactionAnnotation(TypeElement type) {
            return type.getKind() == ElementKind.ANNOTATION_TYPE
                    && (annotationsOf(type).contains("org.springframework.transaction.annotation.Transactional")
                    || annotationsOf(type).contains("jakarta.transaction.Transactional"));
        }

        private static boolean forbidden(String from, String to) {
            return FORBIDDEN.getOrDefault(from.split("\\.", 2)[0], Set.of()).contains(to.split("\\.", 2)[0]);
        }

        private boolean isController(TypeElement type) {
            return type.getKind() != ElementKind.ANNOTATION_TYPE && annotationsOf(type).contains(Controller.class.getName());
        }

        // Spring stereotypes can be composed, including @RestController itself.
        private Set<String> annotationsOf(TypeElement type) {
            return annotations.computeIfAbsent(type, key -> {
                Set<String> names = new HashSet<>();
                collectAnnotations(key, names);
                return names;
            });
        }

        private void collectAnnotations(TypeElement type, Set<String> names) {
            for (var mirror : type.getAnnotationMirrors()) {
                var annotation = (TypeElement) mirror.getAnnotationType().asElement();
                String name = annotation.getQualifiedName().toString();
                if (!name.startsWith("java.lang.annotation.") && names.add(name)) {
                    collectAnnotations(annotation, names);
                }
            }
        }
    }
}
