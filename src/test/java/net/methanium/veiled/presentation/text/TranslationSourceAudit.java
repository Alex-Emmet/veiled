package net.methanium.veiled.presentation.text;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;

final class TranslationSourceAudit {
    private record Sink(String owner, String method, int fixedArguments) {}
    private static final List<Sink> SINKS = List.of(
        new Sink("net.minecraft.network.chat.Component", "translatable", 1),
        new Sink("net.minecraft.network.chat.Component", "translatableWithFallback", 2),
        new Sink("net.methanium.veiled.client.screen.book.reference.RoleBookText", "translated", 1),
        new Sink("net.methanium.veiled.server.runtime.VeiledOperationException", "translated", 1));
    private static final Pattern PLACEHOLDER = Pattern.compile("%%|%(?:(\\d+)\\$)?s");

    record Use(String location, String key, int argumentCount) {}
    record Audit(List<Use> literal, List<String> dynamic) {}

    static Set<Integer> argumentSlots(String text) {
        var matcher = PLACEHOLDER.matcher(text);
        var slots = new TreeSet<Integer>();
        int implicit = 0;
        while (matcher.find()) {
            if (matcher.group().equals("%%")) continue;
            int slot = matcher.group(1) == null ? implicit++ : Integer.parseInt(matcher.group(1)) - 1;
            if (slot < 0) throw new IllegalArgumentException("Invalid translation argument slot");
            slots.add(slot);
        }
        return slots;
    }

    static Audit production(Path root) throws IOException {
        var paths = new ArrayList<Path>();
        for (String directory : List.of("src/java", "engine/src/main/java", "shared-hosting/src/main/java")) {
            try (var files = Files.walk(root.resolve(directory))) {
                files.filter(path -> path.toString().endsWith(".java")).sorted().forEach(paths::add);
            }
        }
        JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
        try (var files = compiler.getStandardFileManager(null, Locale.ROOT, null)) {
            return parse(compiler, files.getJavaFileObjectsFromPaths(paths));
        }
    }

    static Audit parse(JavaCompiler compiler, Iterable<? extends JavaFileObject> files) throws IOException {
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        var task = (JavacTask) compiler.getTask(null, null, diagnostics, List.of("-proc:none"), null, files);
        var positions = Trees.instance(task).getSourcePositions();
        var literal = new ArrayList<Use>();
        var dynamic = new ArrayList<String>();
        for (var unit : task.parse()) {
            var imports = unit.getImports().stream().filter(i -> !i.isStatic())
                .map(i -> i.getQualifiedIdentifier().toString()).collect(java.util.stream.Collectors.toSet());
            var staticImports = unit.getImports().stream().filter(ImportTree::isStatic)
                .map(i -> i.getQualifiedIdentifier().toString()).collect(java.util.stream.Collectors.toSet());
            new TreeScanner<Void, Void>() {
                @Override public Void visitMethodInvocation(MethodInvocationTree call, Void ignored) {
                    if (!call.getArguments().isEmpty()) {
                        for (var sink : SINKS) {
                            if (!matches(sink, call.getMethodSelect(), imports, staticImports)) continue;
                            inspect(call, sink.fixedArguments());
                            break;
                        }
                    }
                    return super.visitMethodInvocation(call, ignored);
                }

                private void inspect(MethodInvocationTree call, int fixedArguments) {
                    long offset = positions.getStartPosition(unit, call);
                    String location = unit.getSourceFile().getName() + ":" + unit.getLineMap().getLineNumber(offset);
                    var args = call.getArguments();
                    int count = args.size() - fixedArguments;
                    if (count == 1 && switch (args.getLast().getKind()) {
                        case IDENTIFIER, MEMBER_SELECT, METHOD_INVOCATION, NEW_ARRAY, TYPE_CAST,
                            CONDITIONAL_EXPRESSION, PARENTHESIZED -> true;
                        default -> false;
                    }) count = -1;
                    auditKey(args.getFirst(), location, count);
                }

                private void auditKey(ExpressionTree expression, String location, int count) {
                    if (expression instanceof ParenthesizedTree grouped) {
                        auditKey(grouped.getExpression(), location, count);
                        return;
                    }
                    if (expression instanceof ConditionalExpressionTree conditional) {
                        auditKey(conditional.getTrueExpression(), location, count);
                        auditKey(conditional.getFalseExpression(), location, count);
                        return;
                    }
                    String key = constantString(expression);
                    if (key == null) {
                        dynamic.add(location + " " + expression);
                    } else if (key.contains(".veiled.")) {
                        literal.add(new Use(location, key, count));
                    }
                }
            }.scan(unit, null);
        }
        var errors = diagnostics.getDiagnostics().stream().filter(d -> d.getKind() == Diagnostic.Kind.ERROR).toList();
        if (!errors.isEmpty()) throw new AssertionError(errors.toString());
        return new Audit(List.copyOf(literal), List.copyOf(dynamic));
    }

    private static boolean matches(Sink sink, ExpressionTree select, Set<String> imports, Set<String> staticImports) {
        String owner = sink.owner();
        int classSeparator = owner.lastIndexOf('.');
        return switch (select) {
            case MemberSelectTree member -> member.getIdentifier().contentEquals(sink.method())
                && (member.getExpression().toString().equals(owner)
                    || member.getExpression().toString().equals(owner.substring(classSeparator + 1))
                        && (imports.contains(owner) || imports.contains(owner.substring(0, classSeparator) + ".*")));
            case IdentifierTree identifier -> identifier.getName().contentEquals(sink.method())
                && (staticImports.contains(owner + "." + sink.method()) || staticImports.contains(owner + ".*"));
            default -> false;
        };
    }

    static List<String> violations(Audit audit, Map<String, String> catalogue) {
        var failures = new ArrayList<String>();
        for (var use : audit.literal()) {
            String text = catalogue.get(use.key());
            if (text == null) {
                failures.add(use.location() + " missing " + use.key());
            } else if (use.argumentCount() >= 0
                    && argumentSlots(text).stream().anyMatch(slot -> slot >= use.argumentCount())) {
                failures.add(use.location() + " supplies too few arguments for " + use.key());
            }
        }
        return failures;
    }

    private static String constantString(ExpressionTree expression) {
        return switch (expression) {
            case LiteralTree literal when literal.getValue() instanceof String text -> text;
            case ParenthesizedTree grouped -> constantString(grouped.getExpression());
            case BinaryTree binary when binary.getKind() == Tree.Kind.PLUS -> {
                String left = constantString(binary.getLeftOperand());
                String right = constantString(binary.getRightOperand());
                yield left == null || right == null ? null : left + right;
            }
            default -> null;
        };
    }
}
