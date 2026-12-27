package com.getpcpanel.template;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import javax.annotation.Nullable;

/**
 * Lets a {@code {{ … }}} tag compare and combine conditions as {@code {{#if …}}} does. In a plain tag Qute runs operators
 * from left to right without precedence and has no {@code !=}, {@code >} or {@code !}; only its {@code #if} section has
 * them all. So {@code a != b} becomes an {@code #if} giving true or false, and {@code a != b ? x : y} one giving x or y.
 */
final class TemplateConditions {
    /** Longest first, so {@code >=} isn't read as {@code >}. */
    private static final List<String> SYMBOLS = List.of("||", "&&", "==", "!=", ">=", "<=", ">", "<");
    /** {@code or} alone gives a default for an empty value, so it makes no condition by itself. */
    private static final Set<String> WORDS = Set.of("and", "eq", "ne", "gt", "ge", "lt", "le", "is");

    private static final Map<String, String> COMPARISONS = Map.ofEntries(Map.entry("==", "eq"), Map.entry("eq", "eq"), Map.entry("is", "eq"), Map.entry("!=", "ne"),
            Map.entry("ne", "ne"), Map.entry(">", "gt"), Map.entry("gt", "gt"), Map.entry(">=", "ge"), Map.entry("ge", "ge"), Map.entry("<", "lt"),
            Map.entry("lt", "lt"), Map.entry("<=", "le"), Map.entry("le", "le"));
    /** What a comparison can stand after and before. */
    private static final Set<String> STARTS = Set.of("(", "&&", "||", "and", "or", "?", ":");
    private static final Set<String> ENDS = Set.of(")", "&&", "||", "and", "or", "?", ":");
    private static final Pattern DECIMAL = Pattern.compile("-?\\d+\\.\\d+");

    private TemplateConditions() {
    }

    /** The Qute tag for an expression: a section when it holds a condition, else the expression itself. */
    static String toQute(String expression) {
        var tokens = tokens(expression);
        return tokens.stream().anyMatch(TemplateConditions::isLogic) ? section(tokens) : "{" + expression + "}";
    }

    /** {@code expression} with its operators apart from what they are about, as Qute wants them. */
    static String spaced(String expression) {
        var tokens = tokens(expression);
        return tokens.stream().anyMatch(TemplateConditions::isLogic) ? join(tokens) : expression;
    }

    private static String section(List<String> tokens) {
        var question = tokens.indexOf("?");
        if (question < 0) {
            return tokens.stream().anyMatch(TemplateConditions::isLogic) ? "{#if " + join(tokens) + "}true{#else}false{/if}" : value(join(tokens));
        }
        var depth = 0;
        for (var i = question + 1; i < tokens.size(); i++) {
            if ("?".equals(tokens.get(i))) {
                depth++;
            } else if (":".equals(tokens.get(i)) && depth-- == 0) {
                return "{#if " + join(tokens.subList(0, question)) + "}" + section(tokens.subList(question + 1, i))
                       + "{#else}" + section(tokens.subList(i + 1, tokens.size())) + "{/if}";
            }
        }
        return "{" + join(tokens) + "}";
    }

    /** Qute takes a tag that starts with a quote for text, so a lone text goes in a choice that always gives it. */
    private static String value(String expression) {
        return expression.startsWith("'") || expression.startsWith("\"") ? "{true ? " + expression + " : ''}" : "{" + expression + "}";
    }

    private static boolean isLogic(String token) {
        return "!".equals(token) || SYMBOLS.contains(token) || WORDS.contains(token);
    }

    /**
     * {@code a > b} as our own function, wherever both sides are a single value: Qute's operators fail on a value that
     * isn't there or isn't a number, and don't know decimals.
     */
    private static List<String> comparisons(List<String> tokens) {
        var result = new ArrayList<String>();
        for (var i = 0; i < tokens.size(); i++) {
            var comparison = i + 2 < tokens.size() ? COMPARISONS.get(tokens.get(i + 1)) : null;
            if (comparison != null && isValue(tokens.get(i)) && isValue(tokens.get(i + 2)) && (i == 0 || STARTS.contains(tokens.get(i - 1)))
                    && (i + 3 == tokens.size() || ENDS.contains(tokens.get(i + 3)))) {
                result.add(TemplateFunctions.COMPARE_NAMESPACE + ":" + comparison + "(" + operand(tokens.get(i)) + "," + operand(tokens.get(i + 2)) + ")");
                i += 2;
            } else {
                result.add(tokens.get(i));
            }
        }
        return result;
    }

    private static boolean isValue(String token) {
        return !isLogic(token) && !ENDS.contains(token) && !STARTS.contains(token);
    }

    /** Qute has no decimals, so one is written as text, which is compared as a number. */
    private static String operand(String token) {
        return DECIMAL.matcher(token).matches() ? "'" + token + "'" : token;
    }

    /** A {@code !} and an opening parenthesis stand against what follows. */
    private static String join(List<String> written) {
        var tokens = comparisons(written);
        var result = new StringBuilder();
        String before = null;
        for (var token : tokens) {
            if (before != null && !"!".equals(before) && !"(".equals(before) && !")".equals(token)) {
                result.append(' ');
            }
            result.append(token);
            before = token;
        }
        return result.toString();
    }

    /** The operands, operators and grouping parentheses; text in quotes and a function's arguments stay in one piece. */
    private static List<String> tokens(String text) {
        var result = new ArrayList<String>();
        var operand = new StringBuilder();
        var parentheses = new ArrayDeque<Boolean>(); // whether each open one holds a function's arguments
        char quote = 0;
        for (var i = 0; i < text.length(); i++) {
            var c = text.charAt(i);
            var inArguments = parentheses.contains(true);
            if (quote != 0 || c == '\'' || c == '"') {
                quote = quote == 0 ? c : quote == c ? 0 : quote;
                operand.append(c);
            } else if (c == '(' && (inArguments || !operand.isEmpty())) {
                parentheses.push(true);
                operand.append(c);
            } else if (c == ')' && inArguments) {
                parentheses.pop();
                operand.append(c);
            } else if (inArguments) {
                operand.append(c);
            } else if (c == '(' || c == ')') {
                flush(operand, result);
                if (c == '(') {
                    parentheses.push(false);
                } else if (!parentheses.isEmpty()) {
                    parentheses.pop();
                }
                result.add(String.valueOf(c));
            } else if (Character.isWhitespace(c)) {
                flush(operand, result);
            } else {
                var symbol = symbolAt(text, i);
                if (symbol != null) {
                    flush(operand, result);
                    result.add(symbol);
                    i += symbol.length() - 1;
                } else if (c == '!' && operand.isEmpty()) {
                    result.add("!");
                } else {
                    operand.append(c);
                }
            }
        }
        flush(operand, result);
        return result;
    }

    @Nullable
    private static String symbolAt(String text, int at) {
        return SYMBOLS.stream().filter(s -> text.startsWith(s, at)).findFirst().orElse(null);
    }

    private static void flush(StringBuilder operand, List<String> result) {
        if (!operand.isEmpty()) {
            result.add(operand.toString());
            operand.setLength(0);
        }
    }
}
