package net.methanium.veiled.presentation.text;

import com.sun.source.tree.*;
import com.sun.source.util.JavacTask;
import com.sun.source.util.TreeScanner;
import com.sun.source.util.Trees;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaCompiler;
import javax.tools.JavaFileObject;
import javax.tools.ToolProvider;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.error.RuleErrorCode;
import net.methanium.veiled.network.ActionFailureProjector;

final class TranslationSourceAudit {
    private record Sink(String owner, String method, int fixedArguments) {}
    private record RuleKey(String code, String translationKey) {}

    private static final String RULE_EXCEPTION = GameRuleException.class.getName();
    private static final String RULE_CODE = RuleErrorCode.class.getName();
    private static final Sink RULE_FACTORY = new Sink(RULE_EXCEPTION, "of", 0);
    private static final Sink RULE_FAILURE = new Sink("net.methanium.veiled.network.VeiledNetworking", "sendFailure", 2);
    private static final Map<String, RuleKey> ENUM_RULE_KEYS = Arrays.stream(RuleErrorCode.values())
        .collect(Collectors.toUnmodifiableMap(Enum::name, code -> {
            var failure = GameRuleException.of(code);
            return new RuleKey(failure.code(), ActionFailureProjector.project(failure).messageKey());
        }));
    private static final Map<String, String> RULE_KEYS = ENUM_RULE_KEYS.values().stream()
        .collect(Collectors.toUnmodifiableMap(RuleKey::code, RuleKey::translationKey));
    private static final List<Sink> SINKS = List.of(
        new Sink("net.minecraft.network.chat.Component", "translatable", 1),
        new Sink("net.minecraft.network.chat.Component", "translatableWithFallback", 2),
        new Sink("net.methanium.veiled.client.screen.book.reference.RoleBookText", "translated", 1),
        new Sink("net.methanium.veiled.server.runtime.VeiledOperationException", "translated", 1));
    private static final Pattern PLACEHOLDER = Pattern.compile("%%|%(?:(\\d+)\\$)?s");

    record Use(String location, String key, int argumentCount) {}
    record Audit(List<Use> literal, List<String> dynamic, List<String> unregisteredRules) {}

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
        var unregisteredRules = new ArrayList<String>();
        for (var unit : task.parse()) {
            var imports = unit.getImports().stream().filter(i -> !i.isStatic())
                .map(i -> i.getQualifiedIdentifier().toString()).collect(Collectors.toSet());
            var staticImports = unit.getImports().stream().filter(ImportTree::isStatic)
                .map(i -> i.getQualifiedIdentifier().toString()).collect(Collectors.toSet());
            String packageName = unit.getPackageName() == null ? "" : unit.getPackageName().toString();
            boolean ruleExceptionImplementation = packageName.equals(GameRuleException.class.getPackageName())
                && unit.getSourceFile().getName().endsWith("/GameRuleException.java");
            new TreeScanner<Void, Void>() {
                @Override public Void visitNewClass(NewClassTree call, Void ignored) {
                    if (!ruleExceptionImplementation && matchesType(call.getIdentifier(), RULE_EXCEPTION, packageName, imports)) {
                        var args = call.getArguments();
                        int count = args.size() == 1 ? 0 : ruleArgumentCount(args.getLast());
                        inspectRuleCode(args.getFirst(), location(call), count, true);
                    }
                    return super.visitNewClass(call, ignored);
                }

                @Override public Void visitMemberReference(MemberReferenceTree reference, Void ignored) {
                    if (reference.getMode() == MemberReferenceTree.ReferenceMode.NEW
                            && matchesType(reference.getQualifierExpression(), RULE_EXCEPTION, packageName, imports)) {
                        unregisteredRules.add(location(reference) + " unregistered rule code via " + reference);
                    }
                    return super.visitMemberReference(reference, ignored);
                }

                @Override public Void visitMethodInvocation(MethodInvocationTree call, Void ignored) {
                    var args = call.getArguments();
                    if (args.size() == 1 && matches(RULE_FACTORY, call.getMethodSelect(), packageName, imports, staticImports)) {
                        inspectRuleCode(args.getFirst(), location(call), 0, false);
                    } else if (args.size() == RULE_FAILURE.fixedArguments() + 1
                            && matches(RULE_FAILURE, call.getMethodSelect(), packageName, imports, staticImports)) {
                        var reason = args.getLast();
                        inspectRuleCode(reason, location(call), 0, containsStringLiteral(reason));
                    }
                    if (!call.getArguments().isEmpty()) {
                        for (var sink : SINKS) {
                            if (!matches(sink, call.getMethodSelect(), packageName, imports, staticImports)) continue;
                            inspect(call, sink.fixedArguments());
                            break;
                        }
                    }
                    return super.visitMethodInvocation(call, ignored);
                }

                private String location(Tree tree) {
                    long offset = positions.getStartPosition(unit, tree);
                    return unit.getSourceFile().getName() + ":" + unit.getLineMap().getLineNumber(offset);
                }

                private void inspectRuleCode(ExpressionTree expression, String location, int count, boolean requireKnown) {
                    if (expression instanceof ParenthesizedTree grouped) {
                        inspectRuleCode(grouped.getExpression(), location, count, requireKnown);
                    } else if (expression instanceof ConditionalExpressionTree conditional) {
                        inspectRuleCode(conditional.getTrueExpression(), location, count, requireKnown);
                        inspectRuleCode(conditional.getFalseExpression(), location, count, requireKnown);
                    } else {
                        String code = constantString(expression);
                        String key = code == null ? enumRuleKey(expression, packageName, imports, staticImports) : RULE_KEYS.get(code);
                        if (key != null) {
                            literal.add(new Use(location, key, count));
                        } else if (requireKnown || code != null) {
                            unregisteredRules.add(location + " unregistered rule code " + expression);
                        }
                    }
                }

                private void inspect(MethodInvocationTree call, int fixedArguments) {
                    var args = call.getArguments();
                    int count = args.size() - fixedArguments;
                    if (count == 1 && switch (args.getLast().getKind()) {
                        case IDENTIFIER, MEMBER_SELECT, METHOD_INVOCATION, NEW_ARRAY, TYPE_CAST,
                            CONDITIONAL_EXPRESSION, PARENTHESIZED -> true;
                        default -> false;
                    }) count = -1;
                    auditKey(args.getFirst(), location(call), count);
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
        return new Audit(List.copyOf(literal), List.copyOf(dynamic), List.copyOf(unregisteredRules));
    }

    private static String enumRuleKey(ExpressionTree expression, String packageName, Set<String> imports,
            Set<String> staticImports) {
        String enumName = switch (expression) {
            case MemberSelectTree member when matchesType(member.getExpression(), RULE_CODE, packageName, imports) ->
                member.getIdentifier().toString();
            case IdentifierTree identifier when staticImports.contains(RULE_CODE + "." + identifier.getName())
                    || staticImports.contains(RULE_CODE + ".*") -> identifier.getName().toString();
            default -> null;
        };
        var key = enumName == null ? null : ENUM_RULE_KEYS.get(enumName);
        return key == null ? null : key.translationKey();
    }

    private static int ruleArgumentCount(ExpressionTree expression) {
        if (expression instanceof MethodInvocationTree invocation
                && (invocation.getMethodSelect().toString().equals("List.of")
                    || invocation.getMethodSelect().toString().equals("java.util.List.of"))) {
            return invocation.getArguments().size();
        }
        return -1;
    }

    private static boolean containsStringLiteral(ExpressionTree expression) {
        return switch (expression) {
            case ParenthesizedTree grouped -> containsStringLiteral(grouped.getExpression());
            case ConditionalExpressionTree conditional -> containsStringLiteral(conditional.getTrueExpression())
                || containsStringLiteral(conditional.getFalseExpression());
            case BinaryTree binary when binary.getKind() == Tree.Kind.PLUS ->
                containsStringLiteral(binary.getLeftOperand()) || containsStringLiteral(binary.getRightOperand());
            default -> constantString(expression) != null;
        };
    }

    private static boolean matches(Sink sink, ExpressionTree select, String packageName, Set<String> imports,
            Set<String> staticImports) {
        String owner = sink.owner();
        return switch (select) {
            case MemberSelectTree member -> member.getIdentifier().contentEquals(sink.method())
                && matchesType(member.getExpression(), owner, packageName, imports);
            case IdentifierTree identifier -> identifier.getName().contentEquals(sink.method())
                && (staticImports.contains(owner + "." + sink.method()) || staticImports.contains(owner + ".*"));
            default -> false;
        };
    }

    private static boolean matchesType(Tree type, String owner, String packageName, Set<String> imports) {
        String name = type.toString();
        int classSeparator = owner.lastIndexOf('.');
        String ownerPackage = owner.substring(0, classSeparator);
        return name.equals(owner) || name.equals(owner.substring(classSeparator + 1))
            && (packageName.equals(ownerPackage) || imports.contains(owner) || imports.contains(ownerPackage + ".*"));
    }

    static List<String> violations(Audit audit, Map<String, String> catalogue) {
        var failures = new ArrayList<>(audit.unregisteredRules());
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
