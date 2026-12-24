package com.jdogo.ai.compute;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * JDogo Compute Mode Engine (Java).
 * Implements safe recursive descent parsing and deterministic evaluation
 * of filter and aggregation expressions over structured tabular data.
 * Zero execution of model text (no eval/scripting engine).
 */
public final class JDogoCompute {

    public static final String COMPUTE_INSTRUCTION =
            "Write a query expression to answer the question: count | count distinct(col) | sum(col) | avg(col) | min(col) | max(col) | [top|bottom] group by col with count|sum(col)|avg(col).\n" +
            "Operators: = != < <= > >= in [..] and or not. is null (null or missing) / is not null / is missing (no such field) / is present (field there, even if null)\n" +
            "min(col) and max(col) also work on text and timestamps. Nested fields: write customer.city.\n" +
            "For lists items[], write items.sku or items.length. Use double quotes for strings.\n" +
            "Examples:\n" +
            "  count where status = \"SHIPPED\"\n" +
            "  count distinct(city)\n" +
            "  group by team with sum(points)\n" +
            "  count where items.length >= 3\n" +
            "Always answer with an expression, even when the schema already shows the number.\n" +
            "Answer with one line: the expression only.";

    public static final String COMPUTE_ROUTING_INSTRUCTION =
            "Write a query expression to answer the question: count | count distinct(col) | sum(col) | avg(col) | min(col) | max(col).\n" +
            "Operators: = != < <= > >= in [..] and or not. is null (null or missing) / is not null / is missing (no such field) / is present (field there, even if null)\n" +
            "min(col) and max(col) also work on text and timestamps. Nested fields: write customer.city.\n" +
            "For lists items[], write items.sku or items.length. Use double quotes for strings.\n" +
            "Examples:\n" +
            "  count where status = \"SHIPPED\"\n" +
            "  count distinct(city)\n" +
            "  count where items.length >= 3\n" +
            "If the question asks to list records, retrieve specific fields, look up an entity, or perform operations not supported by the grammar (such as group-by, percentage/ratios, or row arithmetic like price * qty), answer: NEED_ROWS.\n" +
            "Always answer with an expression when the grammar can express the question, even when the schema already shows the number.\n" +
            "Answer with one line: the expression only, or NEED_ROWS.";

    private static final Pattern NEED_ROWS_RE = Pattern.compile("\\bNEED_ROWS\\b", Pattern.CASE_INSENSITIVE);

    public static boolean isNeedRows(String text) {
        if (text == null) return false;
        return NEED_ROWS_RE.matcher(text).find();
    }

    public record ComputeResult(
            boolean ok,
            Object value,
            String error,
            int matchedRows,
            List<Object> rowRefs,
            boolean rowRefsCapped
    ) {
        public static ComputeResult success(Object val) {
            return new ComputeResult(true, val, null, 0, List.of(), false);
        }
        public static ComputeResult success(Object val, int matchedRows, List<Object> rowRefs, boolean rowRefsCapped) {
            return new ComputeResult(true, val, null, matchedRows, rowRefs, rowRefsCapped);
        }
        public static ComputeResult failure(String err) {
            return new ComputeResult(false, null, err, 0, List.of(), false);
        }
    }

    public static class ParseException extends RuntimeException {
        public ParseException(String msg) {
            super(msg);
        }
    }

    public static class EvalException extends RuntimeException {
        public EvalException(String msg) {
            super(msg);
        }
    }

    // -----------------------------------------------------------------------
    // AST
    // -----------------------------------------------------------------------

    public sealed interface Cond permits Or, And, Not, Compare, In, IsNull, IsNotNull, IsMissing, IsPresent {}

    public sealed interface AggExpr permits Agg, GroupBy, Ratio {}

    public record Query(AggExpr agg, Cond cond) {}

    public record Agg(String name, List<String> path) implements AggExpr {}

    /**
     * Group rows by a key and score each group with count / sum / avg. limit null or 1: the single best group
     * (a tie is an error); limit N > 1: the N best groups, best first (a tie at the cut is an error); rankAll:
     * every group, best first; having: the groups whose score passes (op, number), in first-appearance order.
     */
    public record GroupBy(List<String> groupPath, Agg agg, String order, Integer limit, boolean rankAll,
                          Object[] having) implements AggExpr {
        public GroupBy(List<String> groupPath, Agg agg, String order) {
            this(groupPath, agg, order, null, false, null);
        }
    }

    /** ratio(A, B) = A / B; percent(A) = 100 * A / count; percent(A, B) = 100 * A / B. */
    public record Ratio(Query num, Query den, boolean percent) implements AggExpr {
        public String name() { return percent ? "percent" : "ratio"; }
    }

    public record Or(Cond left, Cond right) implements Cond {}

    public record And(Cond left, Cond right) implements Cond {}

    public record Not(Cond inner) implements Cond {}

    public record Compare(List<String> path, String op, Object value) implements Cond {}

    public record In(List<String> path, List<Object> values) implements Cond {}

    public record IsNull(List<String> path) implements Cond {}

    public record IsNotNull(List<String> path) implements Cond {}

    /** The field is not there at all (a null value is not missing). */
    public record IsMissing(List<String> path) implements Cond {}

    /** The field is there, whatever its value (null included). */
    public record IsPresent(List<String> path) implements Cond {}

    // -----------------------------------------------------------------------
    // Lexer
    // -----------------------------------------------------------------------

    public record Token(String type, Object value, int pos) {}

    private static final Set<String> KEYWORDS = Set.of(
            "count", "sum", "avg", "min", "max",
            "where", "or", "and", "not", "in", "is",
            "null", "true", "false",
            "distinct", "group", "by", "with", "top", "bottom"
    );

    public static List<Token> tokenize(String s) {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        int n = s.length();

        while (i < n) {
            char c = s.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            if (c == '(') {
                tokens.add(new Token("LPAREN", "(", i++));
            } else if (c == ')') {
                tokens.add(new Token("RPAREN", ")", i++));
            } else if (c == '[') {
                tokens.add(new Token("LBRACKET", "[", i++));
            } else if (c == ']') {
                tokens.add(new Token("RBRACKET", "]", i++));
            } else if (c == ',') {
                tokens.add(new Token("COMMA", ",", i++));
            } else if (c == '.') {
                tokens.add(new Token("DOT", ".", i++));
            } else if (c == '=') {
                tokens.add(new Token("OP", "=", i++));
            } else if (c == '!') {
                if (i + 1 < n && s.charAt(i + 1) == '=') {
                    tokens.add(new Token("OP", "!=", i));
                    i += 2;
                } else {
                    throw new ParseException("Unexpected character '!' at pos " + i);
                }
            } else if (c == '<') {
                if (i + 1 < n && s.charAt(i + 1) == '=') {
                    tokens.add(new Token("OP", "<=", i));
                    i += 2;
                } else {
                    tokens.add(new Token("OP", "<", i++));
                }
            } else if (c == '>') {
                if (i + 1 < n && s.charAt(i + 1) == '=') {
                    tokens.add(new Token("OP", ">=", i));
                    i += 2;
                } else {
                    tokens.add(new Token("OP", ">", i++));
                }
            } else if (c == '"' || c == '\'') {
                char quoteChar = c;
                int start = i++;
                StringBuilder sb = new StringBuilder();
                while (i < n && s.charAt(i) != quoteChar) {
                    if (s.charAt(i) == '\\' && i + 1 < n) {
                        i++;
                        sb.append(s.charAt(i));
                    } else {
                        sb.append(s.charAt(i));
                    }
                    i++;
                }
                if (i >= n) {
                    throw new ParseException("Unterminated string literal at pos " + start);
                }
                i++; // closing quote
                tokens.add(new Token("STRING", sb.toString(), start));
            } else if (Character.isDigit(c) || (c == '-' && i + 1 < n && Character.isDigit(s.charAt(i + 1)))) {
                int start = i++;
                while (i < n && (Character.isDigit(s.charAt(i)) || s.charAt(i) == '.')) {
                    i++;
                }
                String numStr = s.substring(start, i);
                try {
                    if (numStr.contains(".")) {
                        tokens.add(new Token("NUMBER", Double.parseDouble(numStr), start));
                    } else {
                        tokens.add(new Token("NUMBER", Long.parseLong(numStr), start));
                    }
                } catch (NumberFormatException e) {
                    throw new ParseException("Invalid number format at pos " + start);
                }
            } else if (Character.isLetter(c) || c == '_') {
                int start = i++;
                while (i < n && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '_')) {
                    i++;
                }
                String word = s.substring(start, i);
                String lower = word.toLowerCase(Locale.ROOT);
                if (KEYWORDS.contains(lower)) {
                    tokens.add(new Token(lower.toUpperCase(Locale.ROOT), lower, start));
                } else {
                    tokens.add(new Token("IDENT", word, start));
                }
            } else {
                throw new ParseException("Unexpected character '" + c + "' at pos " + i);
            }
        }
        tokens.add(new Token("EOF", "", n));
        return tokens;
    }

    // -----------------------------------------------------------------------
    // Parser
    // -----------------------------------------------------------------------

    public static class Parser {
        private final List<Token> tokens;
        private int pos = 0;
        private int depth = 0;

        public Parser(List<Token> tokens) {
            this.tokens = tokens;
        }

        private Token current() {
            return tokens.get(pos);
        }

        private String peekType() {
            return current().type;
        }

        private String peekType(int offset) {
            return tokens.get(Math.min(pos + offset, tokens.size() - 1)).type;
        }

        private static boolean isWord(Token tok, String word) {
            return "IDENT".equals(tok.type) && String.valueOf(tok.value).toLowerCase(Locale.ROOT).equals(word);
        }

        /** ratio(A, B) / percent(A[, B]): A and B are aggregates with their own optional 'where'. */
        private Query parseRatio() {
            boolean percent = String.valueOf(consume().value).toLowerCase(Locale.ROOT).equals("percent");
            consume("LPAREN");
            Query num = parseSimpleQuery();
            Query den = null;
            if ("COMMA".equals(peekType())) {
                consume("COMMA");
                den = parseSimpleQuery();
            } else if (!percent) {
                throw new ParseException("ratio needs two aggregates: ratio(A, B)");
            }
            consume("RPAREN");
            if (!"EOF".equals(peekType())) {
                throw new ParseException("Unexpected token after " + (percent ? "percent" : "ratio") + "(...) at pos " + current().pos);
            }
            return new Query(new Ratio(num, den, percent), null);
        }

        private Query parseSimpleQuery() {
            Agg agg = parseAgg();
            Cond cond = null;
            if ("WHERE".equals(peekType())) {
                consume("WHERE");
                cond = parseCond();
            }
            return new Query(agg, cond);
        }

        private Object[] parseHaving() {
            if (!isWord(current(), "having")) return null;
            consume();
            Token op = current();
            if (!"OP".equals(op.type)) throw new ParseException("having needs a comparison such as '> 10' at pos " + op.pos);
            consume();
            Token num = current();
            if (!"NUMBER".equals(num.type)) throw new ParseException("having compares the group score with a number, at pos " + num.pos);
            consume();
            return new Object[] {op.value, num.value};
        }

        private Token consume() {
            return consume(null);
        }

        private Token consume(String expected) {
            Token tok = current();
            if (expected != null && !tok.type.equals(expected)) {
                throw new ParseException("Expected " + expected + " but got " + tok.type + " at pos " + tok.pos);
            }
            pos++;
            return tok;
        }

        private Token consumeIdent() {
            Token tok = current();
            if ("IDENT".equals(tok.type) || Set.of("GROUP", "BY", "TOP", "BOTTOM", "WITH", "DISTINCT").contains(tok.type)) {
                pos++;
                return tok;
            }
            throw new ParseException("Expected identifier but got " + tok.type + " at pos " + tok.pos);
        }

        public List<String> parsePath() {
            Token tok = consumeIdent();
            if ("LBRACKET".equals(peekType())) {
                consume("LBRACKET");
                consume("RBRACKET");
            }
            List<String> parts = new ArrayList<>();
            parts.add((String) tok.value);
            while ("DOT".equals(peekType())) {
                consume("DOT");
                Token sub = consumeIdent();
                if ("LBRACKET".equals(peekType())) {
                    consume("LBRACKET");
                    consume("RBRACKET");
                }
                parts.add((String) sub.value);
            }
            return parts;
        }

        public Object parseValue() {
            Token tok = current();
            if ("STRING".equals(tok.type)) {
                consume("STRING");
                return tok.value;
            }
            if ("NUMBER".equals(tok.type)) {
                consume("NUMBER");
                return tok.value;
            }
            if ("TRUE".equals(tok.type)) {
                consume("TRUE");
                return Boolean.TRUE;
            }
            if ("FALSE".equals(tok.type)) {
                consume("FALSE");
                return Boolean.FALSE;
            }
            throw new ParseException("Expected value literal but got " + tok.type + " at pos " + tok.pos);
        }

        public Query parseQuery() {
            Token tok = current();
            // 'ratio', 'percent' and 'rank' are not reserved: they only start a query in these positions.
            if ((isWord(tok, "ratio") || isWord(tok, "percent")) && "LPAREN".equals(peekType(1))) {
                return parseRatio();
            }
            boolean rankAll = false;
            if (isWord(tok, "rank") && "GROUP".equals(peekType(1))) {
                consume();
                rankAll = true;
                tok = current();
            }
            String order = "top";
            boolean hasOrder = false;
            Integer limit = null;
            if (Set.of("TOP", "BOTTOM").contains(tok.type) && !rankAll) {
                Token orderTok = consume();
                order = ((String) orderTok.value).toLowerCase(Locale.ROOT);
                hasOrder = true;
                if ("NUMBER".equals(peekType())) {
                    Token numTok = consume();
                    if (!(numTok.value instanceof Long n) || n < 1) {
                        throw new ParseException(order + " needs a whole number of groups, got " + numTok.value);
                    }
                    limit = (int) Math.min(n, Integer.MAX_VALUE);
                }
            }

            Token t = current();
            Cond cond = null;
            AggExpr agg;

            if ("GROUP".equals(t.type)) {
                consume("GROUP");
                consume("BY");
                List<String> groupPath = parsePath();
                consume("WITH");
                Agg subAgg = parseAgg();
                if (!Set.of("count", "sum", "avg").contains(subAgg.name())) {
                    throw new ParseException("group by only supports count, sum, avg; got " + subAgg.name());
                }
                Object[] having = parseHaving();
                if ("WHERE".equals(peekType())) {
                    consume("WHERE");
                    cond = parseCond();
                }
                if (having == null) having = parseHaving();
                agg = new GroupBy(groupPath, subAgg, order, limit, rankAll, having);
            } else {
                agg = parseAgg();
                if ("WHERE".equals(peekType())) {
                    consume("WHERE");
                    cond = parseCond();
                }
                if ("GROUP".equals(peekType())) {
                    consume("GROUP");
                    consume("BY");
                    List<String> groupPath = parsePath();
                    Agg subAgg;
                    if ("WITH".equals(peekType())) {
                        consume("WITH");
                        subAgg = parseAgg();
                    } else {
                        if (!(agg instanceof Agg)) {
                            throw new ParseException("sub-aggregate must be an Agg");
                        }
                        subAgg = (Agg) agg;
                    }
                    if (!Set.of("count", "sum", "avg").contains(subAgg.name())) {
                        throw new ParseException("group by only supports count, sum, avg; got " + subAgg.name());
                    }
                    Object[] having = parseHaving();
                    if ("WHERE".equals(peekType())) {
                        consume("WHERE");
                        Cond c2 = parseCond();
                        cond = (cond != null) ? new And(cond, c2) : c2;
                    }
                    if (having == null) having = parseHaving();
                    agg = new GroupBy(groupPath, subAgg, order, limit, rankAll, having);
                } else if (hasOrder || rankAll) {
                    throw new ParseException((rankAll ? "rank" : order) + " only supported with group by");
                }
            }

            if (!"EOF".equals(peekType())) {
                throw new ParseException("Unexpected token after query at pos " + current().pos);
            }
            return new Query(agg, cond);
        }

        public GroupBy parseGroupBy() {
            String order = "top";
            if (Set.of("TOP", "BOTTOM").contains(peekType())) {
                order = ((String) consume().value).toLowerCase(Locale.ROOT);
                if ("NUMBER".equals(peekType())) {
                    Token numTok = consume();
                    if (!Long.valueOf(1).equals(numTok.value) && !Double.valueOf(1.0).equals(numTok.value)) {
                        throw new ParseException("group by only supports top/bottom 1; got " + numTok.value);
                    }
                }
            }
            consume("GROUP");
            consume("BY");
            List<String> groupPath = parsePath();
            consume("WITH");
            Agg subAgg = parseAgg();
            if (!Set.of("count", "sum", "avg").contains(subAgg.name())) {
                throw new ParseException("group by only supports count, sum, avg; got " + subAgg.name());
            }
            return new GroupBy(groupPath, subAgg, order);
        }

        public Agg parseAgg() {
            Token tok = current();
            if ("COUNT".equals(tok.type)) {
                consume("COUNT");
                if ("DISTINCT".equals(peekType())) {
                    consume("DISTINCT");
                    consume("LPAREN");
                    List<String> path = parsePath();
                    consume("RPAREN");
                    return new Agg("count_distinct", path);
                } else if ("LPAREN".equals(peekType())) {
                    consume("LPAREN");
                    if ("DISTINCT".equals(peekType())) {
                        consume("DISTINCT");
                        List<String> path = parsePath();
                        consume("RPAREN");
                        return new Agg("count_distinct", path);
                    } else if ("RPAREN".equals(peekType())) {
                        consume("RPAREN");
                        return new Agg("count", null);
                    } else {
                        List<String> path = parsePath();
                        consume("RPAREN");
                        return new Agg("count", path);
                    }
                }
                return new Agg("count", null);
            }
            if (isWord(tok, "median") && "LPAREN".equals(peekType(1))) {
                // 'median' is not a reserved word: it is an aggregate only when followed by '('.
                consume();
                consume("LPAREN");
                List<String> path = parsePath();
                consume("RPAREN");
                return new Agg("median", path);
            }
            if (Set.of("SUM", "AVG", "MIN", "MAX").contains(tok.type)) {
                String name = ((String) consume(tok.type).value).toLowerCase(Locale.ROOT);
                consume("LPAREN");
                if ("DISTINCT".equals(peekType())) {
                    throw new ParseException("distinct is only supported with count");
                }
                List<String> path = parsePath();
                consume("RPAREN");
                return new Agg(name, path);
            }
            throw new ParseException("Expected aggregate function at pos " + tok.pos);
        }

        public Cond parseCond() {
            Cond left = parseTerm();
            while ("OR".equals(peekType())) {
                consume("OR");
                Cond right = parseTerm();
                left = new Or(left, right);
            }
            return left;
        }

        public Cond parseTerm() {
            Cond left = parseFactor();
            while ("AND".equals(peekType())) {
                consume("AND");
                Cond right = parseFactor();
                left = new And(left, right);
            }
            return left;
        }

        public Cond parseFactor() {
            if ("NOT".equals(peekType())) {
                consume("NOT");
                depth++;
                if (depth > 32) throw new ParseException("Expression nested too deeply");
                Cond inner = parseFactor();
                depth--;
                return new Not(inner);
            }
            if ("LPAREN".equals(peekType())) {
                consume("LPAREN");
                depth++;
                if (depth > 32) throw new ParseException("Expression nested too deeply");
                Cond inner = parseCond();
                consume("RPAREN");
                depth--;
                return inner;
            }
            return parseCompare();
        }

        public Cond parseCompare() {
            List<String> path = parsePath();
            Token tok = current();
            if ("IS".equals(tok.type)) {
                consume("IS");
                Token nxt = current();
                if ("IDENT".equals(nxt.type) && ("missing".equalsIgnoreCase(String.valueOf(nxt.value))
                        || "present".equalsIgnoreCase(String.valueOf(nxt.value)))) {
                    // 'missing' and 'present' are not reserved words; they only mean this after 'is'
                    consume();
                    return "missing".equalsIgnoreCase(String.valueOf(nxt.value)) ? new IsMissing(path) : new IsPresent(path);
                }
                if ("NOT".equals(peekType())) {
                    consume("NOT");
                    consume("NULL");
                    return new IsNotNull(path);
                }
                consume("NULL");
                return new IsNull(path);
            }
            if ("IN".equals(tok.type)) {
                consume("IN");
                consume("LBRACKET");
                List<Object> values = new ArrayList<>();
                values.add(parseValue());
                while ("COMMA".equals(peekType())) {
                    consume("COMMA");
                    values.add(parseValue());
                }
                consume("RBRACKET");
                return new In(path, values);
            }
            if ("OP".equals(tok.type)) {
                String op = (String) consume("OP").value;
                Object val = parseValue();
                return new Compare(path, op, val);
            }
            throw new ParseException("Expected comparison operator at pos " + tok.pos);
        }
    }

    public static Query parseExpression(String expr) {
        if (expr != null && expr.length() > 2000) {
            throw new ParseException("Expression too long");
        }
        List<Token> tokens = tokenize(expr);
        Parser parser = new Parser(tokens);
        return parser.parseQuery();
    }

    public static boolean isGroupByQuery(String expr) {
        if (expr == null || expr.isBlank()) {
            return false;
        }
        try {
            Query q = parseExpression(expr);
            // Group-by and the other forms not yet validated live (ranked or filtered groups, ratio, percent,
            // median): ask() rejects these unless allowGroupBy is set.
            return q.agg() instanceof GroupBy || q.agg() instanceof Ratio
                    || (q.agg() instanceof Agg a && "median".equals(a.name()));
        } catch (Exception e) {
            return false;
        }
    }

    // -----------------------------------------------------------------------
    // Evaluator
    // -----------------------------------------------------------------------

    @SuppressWarnings("unchecked")
    private static void validatePath(List<String> path, List<?> rows) {
        if (path == null || path.isEmpty() || rows == null || rows.isEmpty()) return;
        List<Object> currentLevel = new ArrayList<>(rows);
        for (String curr : path) {
            List<Object> nextLevel = new ArrayList<>();
            boolean found = false;
            for (Object obj : currentLevel) {
                if (obj == null) continue;
                if (obj instanceof Map<?, ?> map) {
                    if (map.containsKey(curr)) {
                        found = true;
                        nextLevel.add(map.get(curr));
                    }
                } else if (obj instanceof List<?> list) {
                    if ("length".equalsIgnoreCase(curr) || "size".equalsIgnoreCase(curr)) {
                        found = true;
                    }
                    for (Object item : list) {
                        if (item instanceof Map<?, ?> itemMap && itemMap.containsKey(curr)) {
                            found = true;
                            nextLevel.add(itemMap.get(curr));
                        }
                    }
                }
            }
            if (!found) {
                throw new EvalException("Unknown column '" + curr + "'");
            }
            currentLevel = nextLevel;
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> getPathValues(Object obj, List<String> path) {
        if (obj == null) {
            List<Object> r = new ArrayList<>();
            r.add(null);
            return r;
        }
        if (path.isEmpty()) {
            List<Object> r = new ArrayList<>();
            r.add(obj);
            return r;
        }
        String curr = path.get(0);
        List<String> rest = path.subList(1, path.size());

        if (obj instanceof Map<?, ?> map) {
            if (!map.containsKey(curr)) {
                List<Object> r = new ArrayList<>();
                r.add(null);
                return r;
            }
            Object val = map.get(curr);
            if (rest.isEmpty()) {
                List<Object> r = new ArrayList<>();
                r.add(val);
                return r;
            }
            return getPathValues(val, rest);
        } else if (obj instanceof List<?> list) {
            if (path.size() == 1 && ("length".equalsIgnoreCase(curr) || "size".equalsIgnoreCase(curr))) {
                if (list.isEmpty() || !(list.get(0) instanceof Map<?, ?> firstMap) || !firstMap.containsKey(curr)) {
                    List<Object> r = new ArrayList<>();
                    r.add((double) list.size());
                    return r;
                }
            }
            List<Object> res = new ArrayList<>();
            for (Object item : list) {
                res.addAll(getPathValues(item, path));
            }
            return res;
        }
        throw new EvalException("Cannot traverse path '" + curr + "' on non-object " + obj.getClass().getSimpleName());
    }

    private static boolean compareValues(Object a, String op, Object b) {
        if (a == null || b == null) {
            if ("=".equals(op)) return a == b;
            if ("!=".equals(op)) return a != b;
            return false;
        }

        boolean aIsNum = a instanceof Number && !(a instanceof Boolean);
        boolean bIsNum = b instanceof Number && !(b instanceof Boolean);

        if (aIsNum != bIsNum) {
            throw new EvalException("Type mismatch: cannot compare " + a.getClass().getSimpleName() + " with " + b.getClass().getSimpleName());
        }

        if (a instanceof Boolean aBool || b instanceof Boolean bBool) {
            if (!(a instanceof Boolean) || !(b instanceof Boolean)) {
                throw new EvalException("Type mismatch: cannot compare boolean with " + b.getClass().getSimpleName());
            }
            boolean bVal = (Boolean) b;
            boolean aVal = (Boolean) a;
            if ("=".equals(op)) return aVal == bVal;
            if ("!=".equals(op)) return aVal != bVal;
            throw new EvalException("Unsupported operator '" + op + "' for booleans");
        }

        if (a instanceof String aStr && b instanceof String bStr) {
            int cmp = aStr.compareTo(bStr);
            return switch (op) {
                case "=" -> cmp == 0;
                case "!=" -> cmp != 0;
                case "<" -> cmp < 0;
                case "<=" -> cmp <= 0;
                case ">" -> cmp > 0;
                case ">=" -> cmp >= 0;
                default -> throw new EvalException("Unsupported operator: " + op);
            };
        }

        if (aIsNum && bIsNum) {
            double aVal = ((Number) a).doubleValue();
            double bVal = ((Number) b).doubleValue();
            return switch (op) {
                case "=" -> Double.compare(aVal, bVal) == 0;
                case "!=" -> Double.compare(aVal, bVal) != 0;
                case "<" -> aVal < bVal;
                case "<=" -> aVal <= bVal;
                case ">" -> aVal > bVal;
                case ">=" -> aVal >= bVal;
                default -> throw new EvalException("Unsupported operator: " + op);
            };
        }

        throw new EvalException("Unsupported comparison between " + a.getClass().getSimpleName() + " and " + b.getClass().getSimpleName());
    }

    /** For each place the path leads to, whether its last field is there (null counts as there). */
    static List<Boolean> fieldPresent(Object obj, List<String> path) {
        if (path.isEmpty()) return List.of(true);
        if (obj instanceof List<?> l) {
            List<Boolean> res = new ArrayList<>();
            for (Object item : l) res.addAll(fieldPresent(item, path));
            return res;
        }
        if (!(obj instanceof Map<?, ?> m) || !m.containsKey(path.get(0))) return List.of(false);
        if (path.size() == 1) return List.of(true);
        Object nxt = m.get(path.get(0));
        if (nxt == null) return List.of(false);
        return fieldPresent(nxt, path.subList(1, path.size()));
    }

    /** A leaf name that is not a top-level column but sits under exactly one nested object or list
     *  ({@code city} for {@code customer.city}) is completed. Anything else is left for validation. */
    private static List<String> resolvePath(List<String> path, List<?> rows) {
        if (path == null || path.isEmpty() || rows.isEmpty()) return path;
        String head = path.get(0);
        List<Map<?, ?>> sample = new ArrayList<>();
        for (Object r : rows.subList(0, Math.min(200, rows.size()))) if (r instanceof Map<?, ?> m) sample.add(m);
        if ("length".equalsIgnoreCase(head) || "size".equalsIgnoreCase(head)) return path;
        for (Map<?, ?> m : sample) if (m.containsKey(head)) return path;
        Set<String> parents = new LinkedHashSet<>();
        for (Map<?, ?> m : sample) {
            for (Map.Entry<?, ?> e : m.entrySet()) {
                Object v = e.getValue();
                if (v instanceof Map<?, ?> inner && inner.containsKey(head)) parents.add(String.valueOf(e.getKey()));
                else if (v instanceof List<?> items) {
                    for (Object it : items) {
                        if (it instanceof Map<?, ?> im && im.containsKey(head)) { parents.add(String.valueOf(e.getKey())); break; }
                    }
                }
            }
        }
        if (parents.size() != 1) return path;
        List<String> out = new ArrayList<>();
        out.add(parents.iterator().next());
        out.addAll(path);
        return out;
    }

    private static Cond resolveCond(Cond c, List<?> rows) {
        if (c == null) return null;
        if (c instanceof And a) return new And(resolveCond(a.left(), rows), resolveCond(a.right(), rows));
        if (c instanceof Or o) return new Or(resolveCond(o.left(), rows), resolveCond(o.right(), rows));
        if (c instanceof Not n) return new Not(resolveCond(n.inner(), rows));
        if (c instanceof Compare cmp) return new Compare(resolvePath(cmp.path(), rows), cmp.op(), cmp.value());
        if (c instanceof In in) return new In(resolvePath(in.path(), rows), in.values());
        if (c instanceof IsNull n) return new IsNull(resolvePath(n.path(), rows));
        if (c instanceof IsNotNull n) return new IsNotNull(resolvePath(n.path(), rows));
        if (c instanceof IsMissing n) return new IsMissing(resolvePath(n.path(), rows));
        if (c instanceof IsPresent n) return new IsPresent(resolvePath(n.path(), rows));
        return c;
    }

    private static Agg resolveAgg(Agg a, List<?> rows) {
        return a == null ? null : new Agg(a.name(), resolvePath(a.path(), rows));
    }

    static Query resolveQuery(Query q, List<?> rows) {
        if (q == null) return null;
        AggExpr agg = q.agg();
        if (agg instanceof Agg a) agg = resolveAgg(a, rows);
        else if (agg instanceof GroupBy g) agg = new GroupBy(resolvePath(g.groupPath(), rows), resolveAgg(g.agg(), rows),
                g.order(), g.limit(), g.rankAll(), g.having());
        else if (agg instanceof Ratio r) agg = new Ratio(resolveQuery(r.num(), rows), resolveQuery(r.den(), rows), r.percent());
        return new Query(agg, resolveCond(q.cond(), rows));
    }

    private static List<List<String>> getCondPaths(Cond c) {
        if (c instanceof IsMissing m) return List.of(m.path());
        if (c instanceof IsPresent m) return List.of(m.path());
        if (c instanceof Compare cmp) return List.of(cmp.path());
        if (c instanceof In inCond) return List.of(inCond.path());
        if (c instanceof IsNull isNull) return List.of(isNull.path());
        if (c instanceof IsNotNull isNotNull) return List.of(isNotNull.path());
        if (c instanceof And andCond) {
            List<List<String>> res = new ArrayList<>();
            res.addAll(getCondPaths(andCond.left()));
            res.addAll(getCondPaths(andCond.right()));
            return res;
        }
        if (c instanceof Or orCond) {
            List<List<String>> res = new ArrayList<>();
            res.addAll(getCondPaths(orCond.left()));
            res.addAll(getCondPaths(orCond.right()));
            return res;
        }
        if (c instanceof Not notCond) {
            return getCondPaths(notCond.inner());
        }
        return List.of();
    }

    private static List<Cond> flattenAnd(Cond c) {
        if (c instanceof And andCond) {
            List<Cond> res = new ArrayList<>();
            res.addAll(flattenAnd(andCond.left()));
            res.addAll(flattenAnd(andCond.right()));
            return res;
        }
        return List.of(c);
    }

    private static boolean isItemCond(Cond c, String listName) {
        List<List<String>> paths = getCondPaths(c);
        if (paths.isEmpty()) return false;
        for (List<String> p : paths) {
            if (p.isEmpty() || !p.get(0).equals(listName)) return false;
            if (p.size() < 2) return false;
            if (p.size() == 2 && ("length".equalsIgnoreCase(p.get(1)) || "size".equalsIgnoreCase(p.get(1)))) {
                return false;
            }
        }
        return true;
    }

    public static boolean evalCond(Cond cond, Object row) {
        if (cond instanceof Or orCond) {
            return evalCond(orCond.left, row) || evalCond(orCond.right, row);
        }
        if (cond instanceof And andCond) {
            List<Cond> conjuncts = flattenAnd(andCond);
            Set<Cond> handled = Collections.newSetFromMap(new IdentityHashMap<>());
            if (row instanceof Map<?, ?> map) {
                for (Map.Entry<?, ?> entry : map.entrySet()) {
                    String key = String.valueOf(entry.getKey());
                    if (entry.getValue() instanceof List<?> list && !list.isEmpty()) {
                        List<Cond> itemConds = new ArrayList<>();
                        for (Cond c : conjuncts) {
                            if (isItemCond(c, key)) itemConds.add(c);
                        }
                        if (itemConds.size() > 1) {
                            boolean matchedAny = false;
                            for (Object item : list) {
                                Map<String, Object> subEnv = Collections.singletonMap(key, Collections.singletonList(item));
                                boolean itemOk = true;
                                for (Cond ic : itemConds) {
                                    if (!evalCond(ic, subEnv)) {
                                        itemOk = false;
                                        break;
                                    }
                                }
                                if (itemOk) {
                                    matchedAny = true;
                                    break;
                                }
                            }
                            if (!matchedAny) return false;
                            handled.addAll(itemConds);
                        }
                    }
                }
            }
            for (Cond c : conjuncts) {
                if (!handled.contains(c)) {
                    if (!evalCond(c, row)) return false;
                }
            }
            return true;
        }
        if (cond instanceof Not notCond) {
            return !evalCond(notCond.inner, row);
        }
        if (cond instanceof Compare cmp) {
            List<Object> vals = getPathValues(row, cmp.path);
            for (Object v : vals) {
                if (compareValues(v, cmp.op, cmp.value)) return true;
            }
            return false;
        }
        if (cond instanceof In inCond) {
            List<Object> vals = getPathValues(row, inCond.path);
            for (Object v : vals) {
                if (v != null) {
                    for (Object target : inCond.values) {
                        if (compareValues(v, "=", target)) return true;
                    }
                }
            }
            return false;
        }
        if (cond instanceof IsNull isNull) {
            List<Object> vals = getPathValues(row, isNull.path);
            for (Object v : vals) {
                if (v == null) return true;
            }
            return false;
        }
        if (cond instanceof IsNotNull isNotNull) {
            List<Object> vals = getPathValues(row, isNotNull.path);
            for (Object v : vals) {
                if (v != null) return true;
            }
            return false;
        }
        if (cond instanceof IsMissing m) return !fieldPresent(row, m.path()).contains(true);
        if (cond instanceof IsPresent m) return fieldPresent(row, m.path()).contains(true);
        throw new EvalException("Unknown condition node");
    }

    public static List<Object> collectAggregateValues(Object row, List<String> aggPath, Cond cond) {
        String topKey = aggPath.get(0);
        if (row instanceof Map<?, ?> map && map.get(topKey) instanceof List<?> items) {
            List<String> subPath = aggPath.subList(1, aggPath.size());
            List<Object> res = new ArrayList<>();
            for (Object item : items) {
                boolean itemMatches = true;
                if (cond != null) {
                    try {
                        itemMatches = evalCond(cond, Collections.singletonMap(topKey, Collections.singletonList(item)));
                    } catch (Exception e) {
                        itemMatches = true;
                    }
                }
                if (itemMatches) {
                    res.addAll(getPathValues(item, subPath));
                }
            }
            return res;
        }
        return getPathValues(row, aggPath);
    }

    public static final int MAX_DATASET_ROWS = 1_000_000;

    /** Most row references a result carries. */
    public static final int ROW_REFS_CAP = 1000;

    /** Evaluates without row references; see {@link #runCompute(String, Object, boolean)}. */
    public static ComputeResult runCompute(String expr, Object data) {
        return runCompute(expr, data, false);
    }

    /**
     * @param withRefs fill {@code rowRefs} with the ID (or else index) of up to 1,000 matching rows. Finding the
     *                 ID column costs a pass over the data, so plain compute leaves it off.
     */
    public static ComputeResult runCompute(String expr, Object data, boolean withRefs) {
        if (expr != null && expr.length() > 2000) {
            return ComputeResult.failure("Parse error: Expression too long");
        }
        List<?> rows;
        if (data instanceof List<?> l) {
            rows = l;
        } else if (data instanceof Map<?, ?> m) {
            rows = List.of(m);
        } else {
            return ComputeResult.failure("Data must be a list of records");
        }

        if (rows.size() > MAX_DATASET_ROWS) {
            return ComputeResult.failure("Dataset exceeds maximum limit of 1,000,000 rows");
        }

        Query query;
        try {
            query = parseExpression(expr);
        } catch (ParseException e) {
            return ComputeResult.failure("Parse error: " + e.getMessage());
        } catch (Throwable t) {
            return ComputeResult.failure("Parse error: " + t.getMessage());
        }

        query = resolveQuery(query, rows);
        return evaluate(query, rows, withRefs);
    }

    private static ComputeResult evaluateRatio(Ratio r, List<?> rows, boolean withRefs) {
        if (r.den() == null && !(r.num().agg() instanceof Agg a && "count".equals(a.name()))) {
            // percent(A) divides by the row count, which only makes sense when A counts rows
            return ComputeResult.failure(r.name() + " of a sum or average needs a denominator, for example "
                    + r.name() + "(sum(x) where ..., sum(x))");
        }
        ComputeResult num = evaluate(r.num(), rows, withRefs);
        if (!num.ok()) return num;
        Object denValue = (double) rows.size();
        if (r.den() != null) {
            ComputeResult den = evaluate(r.den(), rows, false);
            if (!den.ok()) return den;
            denValue = den.value();
        }
        if (!(num.value() instanceof Number n) || !(denValue instanceof Number d)) {
            return ComputeResult.failure(r.name() + " needs numeric parts");
        }
        if (d.doubleValue() == 0) return ComputeResult.failure(r.name() + ": the denominator is 0");
        double value = n.doubleValue() / d.doubleValue();
        return ComputeResult.success(r.percent() ? value * 100 : value, num.matchedRows(), num.rowRefs(), num.rowRefsCapped());
    }

    private static ComputeResult evaluate(Query query, List<?> rows, boolean withRefs) {
        if (query.agg instanceof Ratio r) return evaluateRatio(r, rows, withRefs);
        try {
            String aggName;
            if (query.agg instanceof Agg a) {
                aggName = a.name();
            } else if (query.agg instanceof GroupBy) {
                aggName = "group_by";
            } else {
                return ComputeResult.failure("Unknown query target");
            }

            if (rows.isEmpty()) {
                if (Set.of("count", "count_distinct", "sum").contains(aggName)) return ComputeResult.success(0.0, 0, List.of(), false);
                if (Set.of("avg", "min", "max", "median").contains(aggName)) return ComputeResult.success(null, 0, List.of(), false);
                if (query.agg instanceof GroupBy g) {
                    boolean many = g.rankAll() || g.having() != null || (g.limit() != null && g.limit() > 1);
                    return ComputeResult.success(many ? new ArrayList<>() : null, 0, List.of(), false);
                }
            }

            List<List<String>> pathsToValidate = new ArrayList<>();
            if (query.agg instanceof GroupBy g) {
                pathsToValidate.add(g.groupPath());
                if (g.agg().path() != null) pathsToValidate.add(g.agg().path());
            } else if (query.agg instanceof Agg a) {
                if (a.path() != null) pathsToValidate.add(a.path());
            }
            if (query.cond != null) pathsToValidate.addAll(getCondPaths(query.cond));
            for (List<String> p : pathsToValidate) {
                validatePath(p, rows);
            }

            List<Object> matchingRows = new ArrayList<>();
            for (Object r : rows) {
                if (query.cond == null || evalCond(query.cond, r)) matchingRows.add(r);
            }
            int matchedRows = matchingRows.size();
            List<Object> rowRefs = new ArrayList<>();
            if (withRefs) {
                String idCol = com.jdogo.ai.JDogoAI.findIdColumn(rows, null);
                for (int i = 0; i < rows.size() && rowRefs.size() < ROW_REFS_CAP; i++) {
                    Object r = rows.get(i);
                    if (query.cond == null || evalCond(query.cond, r)) {
                        rowRefs.add(idCol != null && r instanceof Map<?, ?> m && m.containsKey(idCol) ? m.get(idCol) : i);
                    }
                }
            }
            boolean rowRefsCapped = withRefs && matchedRows > ROW_REFS_CAP;

            if ("count".equals(aggName)) {
                return ComputeResult.success((double) matchedRows, matchedRows, rowRefs, rowRefsCapped);
            }

            if ("count_distinct".equals(aggName)) {
                Agg a = (Agg) query.agg;
                List<String> aggPath = a.path();
                if (aggPath == null) {
                    return ComputeResult.failure("count distinct requires column path");
                }
                Set<Object> uniqueVals = new HashSet<>();
                for (Object r : matchingRows) {
                    List<Object> vals = collectAggregateValues(r, aggPath, query.cond);
                    for (Object v : vals) {
                        if (v != null) {
                            if (v instanceof Number num && num.doubleValue() == Math.rint(num.doubleValue())) {
                                v = Long.valueOf(num.longValue());
                            }
                            uniqueVals.add(Map.entry(v.getClass().getName(), v));
                        }
                    }
                }
                return ComputeResult.success((double) uniqueVals.size(), matchedRows, rowRefs, rowRefsCapped);
            }

            if (query.agg instanceof GroupBy g) {
                Map<Object, List<Object>> groups = new LinkedHashMap<>();
                for (Object r : matchingRows) {
                    List<Object> gVals = getPathValues(r, g.groupPath());
                    for (Object gVal : gVals) {
                        if (gVal != null) {
                            groups.computeIfAbsent(gVal, k -> new ArrayList<>()).add(r);
                        }
                    }
                }

                if (groups.isEmpty()) {
                    return ComputeResult.success(null, matchedRows, rowRefs, rowRefsCapped);
                }

                String subAggName = g.agg().name();
                List<String> subAggPath = g.agg().path();

                record GroupScore(Object key, double score, int idx) {}
                List<GroupScore> groupScores = new ArrayList<>();
                int gIdx = 0;

                for (Map.Entry<Object, List<Object>> entry : groups.entrySet()) {
                    Object gKey = entry.getKey();
                    List<Object> gRows = entry.getValue();
                    int currIdx = gIdx++;
                    Double score = null;

                    if ("count".equals(subAggName)) {
                        score = (double) gRows.size();
                    } else {
                        List<Number> vals = new ArrayList<>();
                        boolean finite = true;
                        for (Object r : gRows) {
                            List<Object> rowVals = collectAggregateValues(r, subAggPath, query.cond);
                            for (Object v : rowVals) {
                                if (v != null) {
                                    if (!(v instanceof Number) || v instanceof Boolean) {
                                        return ComputeResult.failure("Non-numeric value in " + subAggName + ": " + v);
                                    }
                                    vals.add((Number) v);
                                    if ((v instanceof Double || v instanceof Float) && !Double.isFinite(((Number) v).doubleValue())) finite = false;
                                }
                            }
                        }
                        if (vals.isEmpty()) {
                            score = "sum".equals(subAggName) ? 0.0 : null;
                        } else if (!finite) {
                            double s = 0.0;
                            for (Number d : vals) s += d.doubleValue();
                            score = "sum".equals(subAggName) ? s : s / vals.size();
                        } else if ("sum".equals(subAggName)) {
                            score = asWritten(vals).doubleValue(); // the exact total, rounded once: groups rank by the totals they report
                        } else if ("avg".equals(subAggName)) {
                            score = asWritten(vals).divide(BigDecimal.valueOf(vals.size()), EXACT).doubleValue();
                        }
                    }

                    if (score != null) {
                        groupScores.add(new GroupScore(gKey, score, currIdx));
                    }
                }

                if (g.having() != null) {
                    List<Object> keys = new ArrayList<>();
                    for (GroupScore gs : groupScores) {
                        if (compareValues(gs.score(), (String) g.having()[0], g.having()[1])) keys.add(gs.key());
                    }
                    return ComputeResult.success(keys, matchedRows, rowRefs, rowRefsCapped);
                }
                if (g.rankAll()) {
                    List<GroupScore> ordered = new ArrayList<>(groupScores);
                    ordered.sort(Comparator.comparingDouble((GroupScore x) -> -x.score()).thenComparingInt(GroupScore::idx));
                    List<Object> keys = new ArrayList<>();
                    for (GroupScore gs : ordered) keys.add(gs.key());
                    return ComputeResult.success(keys, matchedRows, rowRefs, rowRefsCapped);
                }
                if (g.limit() != null && g.limit() > 1) {
                    double sign = "top".equalsIgnoreCase(g.order()) ? -1 : 1;
                    List<GroupScore> ordered = new ArrayList<>(groupScores);
                    ordered.sort(Comparator.comparingDouble((GroupScore x) -> sign * x.score()).thenComparingInt(GroupScore::idx));
                    int n = g.limit();
                    if (ordered.size() > n && ordered.get(n - 1).score() == ordered.get(n).score()) {
                        double cut = ordered.get(n - 1).score();
                        StringBuilder sb = new StringBuilder();
                        for (GroupScore gs : ordered) {
                            if (gs.score() == cut) {
                                if (sb.length() > 0) sb.append(", ");
                                sb.append(gs.key());
                            }
                        }
                        return ComputeResult.failure("Tie at position " + n + " between groups: " + sb);
                    }
                    List<Object> keys = new ArrayList<>();
                    for (int i = 0; i < Math.min(n, ordered.size()); i++) keys.add(ordered.get(i).key());
                    return ComputeResult.success(keys, matchedRows, rowRefs, rowRefsCapped);
                }

                if (groupScores.isEmpty()) {
                    return ComputeResult.success(null, matchedRows, rowRefs, rowRefsCapped);
                }

                boolean isTop = "top".equalsIgnoreCase(g.order());
                if (isTop) {
                    groupScores.sort((a, b) -> Double.compare(b.score(), a.score()));
                } else {
                    groupScores.sort((a, b) -> Double.compare(a.score(), b.score()));
                }

                double winningScore = groupScores.get(0).score();
                List<GroupScore> tied = new ArrayList<>();
                for (GroupScore gs : groupScores) {
                    if (gs.score() == winningScore) {
                        tied.add(gs);
                    }
                }
                if (tied.size() > 1) {
                    tied.sort(Comparator.comparingInt(GroupScore::idx));
                    StringBuilder sb = new StringBuilder();
                    for (int i = 0; i < tied.size(); i++) {
                        if (i > 0) sb.append(", ");
                        sb.append(tied.get(i).key());
                    }
                    return ComputeResult.failure("Tie between groups: " + sb);
                }

                return ComputeResult.success(groupScores.get(0).key(), matchedRows, rowRefs, rowRefsCapped);
            }

            List<String> aggPath = ((Agg) query.agg).path();
            if (aggPath == null) {
                return ComputeResult.failure("Aggregate '" + aggName + "' requires path");
            }

            List<Double> values = new ArrayList<>();
            List<Number> raw = new ArrayList<>();   // the values as given, for exact sums
            List<String> texts = new ArrayList<>();
            boolean minMax = "min".equals(aggName) || "max".equals(aggName);
            for (Object r : matchingRows) {
                List<Object> vals = collectAggregateValues(r, aggPath, query.cond);
                for (Object v : vals) {
                    if (v != null) {
                        if (v instanceof String str && minMax) {
                            texts.add(str);   // text and ISO timestamps compare as text
                            continue;
                        }
                        if (!(v instanceof Number) || v instanceof Boolean) {
                            return ComputeResult.failure("Non-numeric value in " + aggName + ": " + v);
                        }
                        values.add(((Number) v).doubleValue());
                        raw.add((Number) v);
                    }
                }
            }
            if (!texts.isEmpty()) {
                if (!values.isEmpty()) return ComputeResult.failure("Mixed text and numbers in " + aggName);
                String pick = "min".equals(aggName) ? Collections.min(texts) : Collections.max(texts);
                return ComputeResult.success(pick, matchedRows, rowRefs, rowRefsCapped);
            }

            for (Number n : raw) {
                if ((n instanceof Double || n instanceof Float) && !Double.isFinite(n.doubleValue())) {
                    return ComputeResult.failure("Value out of range in " + aggName + ": a value is not a finite number");
                }
            }
            if ("sum".equals(aggName)) {
                return ComputeResult.success(exactSum(raw), matchedRows, rowRefs, rowRefsCapped);
            }
            if ("avg".equals(aggName)) {
                if (values.isEmpty()) return ComputeResult.success(null, matchedRows, rowRefs, rowRefsCapped);
                double avg = asWritten(raw).divide(BigDecimal.valueOf(raw.size()), EXACT).doubleValue();
                if (!Double.isFinite(avg)) return ComputeResult.failure("Value out of range in avg: the result is not a finite number");
                return ComputeResult.success(avg, matchedRows, rowRefs, rowRefsCapped);
            }
            if ("min".equals(aggName)) {
                if (values.isEmpty()) return ComputeResult.success(null, matchedRows, rowRefs, rowRefsCapped);
                double min = values.get(0);
                for (double d : values) if (d < min) min = d;
                return ComputeResult.success(min, matchedRows, rowRefs, rowRefsCapped);
            }
            if ("max".equals(aggName)) {
                if (values.isEmpty()) return ComputeResult.success(null, matchedRows, rowRefs, rowRefsCapped);
                double max = values.get(0);
                for (double d : values) if (d > max) max = d;
                return ComputeResult.success(max, matchedRows, rowRefs, rowRefsCapped);
            }
            if ("median".equals(aggName)) {
                if (values.isEmpty()) return ComputeResult.success(null, matchedRows, rowRefs, rowRefsCapped);
                List<Double> ordered = new ArrayList<>(values);
                Collections.sort(ordered);
                int mid = ordered.size() / 2;
                return ComputeResult.success(ordered.size() % 2 == 1 ? ordered.get(mid) : ordered.get(mid - 1) / 2 + ordered.get(mid) / 2, matchedRows, rowRefs, rowRefsCapped);
            }

            return ComputeResult.failure("Unknown aggregate: " + aggName);
        } catch (EvalException e) {
            return ComputeResult.failure(e.getMessage());
        } catch (Throwable t) {
            return ComputeResult.failure("Evaluation error: " + t.getMessage());
        }
    }

    // -----------------------------------------------------------------------
    // Schema Card Generator
    // -----------------------------------------------------------------------

    private static final Pattern ISO_TS =
            Pattern.compile("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(\\.\\d+)?(Z|[+-]\\d{2}:\\d{2})$");

    public static String generateSchemaCard(Object data) {
        if (!(data instanceof List<?> list) || list.isEmpty()) {
            return "Table: 0 rows\nColumns:";
        }

        int nRows = list.size();
        List<String> lines = new ArrayList<>();
        lines.add("Table: " + nRows + " rows");
        lines.add("Columns:");

        List<String> cols = new ArrayList<>();
        Set<String> seen = new HashSet<>();

        int limit = Math.min(50, list.size());
        for (int i = 0; i < limit; i++) {
            explore(list.get(i), "", cols, seen);
        }

        for (String col : cols) {
            if (col.endsWith("[]")) {
                List<String> baseParts = List.of(col.substring(0, col.length() - 2).split("\\."));
                List<Integer> lens = new ArrayList<>();
                int nullCount = 0;
                for (Object r : list) {
                    Object v = getSingle(r, baseParts);
                    if (v == null) {
                        nullCount++;
                    } else if (v instanceof List<?> l) {
                        lens.add(l.size());
                    } else {
                        nullCount++;
                    }
                }
                int minL = lens.isEmpty() ? 0 : Collections.min(lens);
                int maxL = lens.isEmpty() ? 0 : Collections.max(lens);
                String typeStr = "list of " + minL + ".." + maxL;
                if (nullCount > 0) {
                    typeStr += ", nulls: " + nullCount;
                }
                lines.add("- " + col + " (" + typeStr + ")");
                continue;
            }

            List<String> parts = List.of(col.split("\\."));
            List<Object> vals = new ArrayList<>();
            for (Object r : list) {
                vals.addAll(collectSchemaValues(r, parts));
            }

            int nullCount = 0;
            int missingCount = 0;
            if (col.contains("[]")) {
                int idx = col.indexOf("[]");
                List<String> listParts = List.of(col.substring(0, idx).split("\\."));
                List<String> subParts = idx + 3 < col.length() ? List.of(col.substring(idx + 3).split("\\.")) : List.of();

                for (Object r : list) {
                    List<Object> currObjs = List.of(r);
                    for (String p : listParts) {
                        List<Object> nextObjs = new ArrayList<>();
                        for (Object obj : currObjs) {
                            if (obj instanceof Map<?, ?> m && m.containsKey(p)) {
                                nextObjs.add(m.get(p));
                            }
                        }
                        currObjs = nextObjs;
                    }
                    for (Object obj : currObjs) {
                        if (obj instanceof List<?> l) {
                            for (Object item : l) {
                                List<Object> itemVals = collectSchemaValues(item, subParts);
                                if (itemVals.isEmpty() || itemVals.stream().anyMatch(Objects::isNull)) {
                                    nullCount++;
                                }
                            }
                        }
                    }
                }
            } else {
                for (Object r : list) {
                    if (!fieldPresent(r, parts).contains(true)) {
                        missingCount++;   // the field is not there at all
                        continue;
                    }
                    List<Object> rowVals = collectSchemaValues(r, parts);
                    if (rowVals.isEmpty() || rowVals.stream().anyMatch(Objects::isNull)) {
                        nullCount++;
                    }
                }
            }

            List<Object> nonNullVals = vals.stream().filter(Objects::nonNull).toList();
            String colType = "string";
            String desc = "";

            if (nonNullVals.isEmpty()) {
                colType = "null";
                desc = "null [all null]";
            } else if (nonNullVals.stream().allMatch(v -> v instanceof Boolean)) {
                colType = "boolean";
                Set<Boolean> distinctSet = new TreeSet<>((Boolean a, Boolean b) -> a.compareTo(b));
                for (Object v : nonNullVals) distinctSet.add((Boolean) v);
                List<String> bVals = new ArrayList<>();
                for (boolean b : distinctSet) bVals.add(b ? "true" : "false");
                desc = "[" + String.join(", ", bVals) + "]";
            } else if (nonNullVals.stream().allMatch(v -> v instanceof Number && !(v instanceof Boolean))) {
                colType = "number";
                double minV = ((Number) nonNullVals.get(0)).doubleValue();
                double maxV = minV;
                for (Object v : nonNullVals) {
                    double d = ((Number) v).doubleValue();
                    if (d < minV) minV = d;
                    if (d > maxV) maxV = d;
                }

                Set<String> seenEx = new HashSet<>();
                List<String> examples = new ArrayList<>();
                for (Object v : nonNullVals) {
                    String s = formatNumber((Number) v);
                    if (!seenEx.contains(s)) {
                        seenEx.add(s);
                        examples.add(s);
                        if (examples.size() == 3) break;
                    }
                }
                desc = formatDouble(minV) + ".." + formatDouble(maxV) + " [e.g. " + String.join(", ", examples) + "]";
            } else {
                colType = "string";
                Set<String> seenEx = new HashSet<>();
                List<String> distinct = new ArrayList<>();
                for (Object v : nonNullVals) {
                    String s = String.valueOf(v);
                    if (!seenEx.contains(s)) {
                        seenEx.add(s);
                        distinct.add(s);
                    }
                }
                if (distinct.size() <= 30) {
                    List<String> sortedD = new ArrayList<>(distinct);
                    Collections.sort(sortedD);
                    List<String> quoted = new ArrayList<>();
                    for (String s : sortedD) quoted.add("\"" + escapeString(s) + "\"");
                    desc = "[" + String.join(", ", quoted) + "]";
                } else if (distinct.stream().allMatch(d -> ISO_TS.matcher(d).matches())) {
                    desc = distinct.size() + " timestamps, " + Collections.min(distinct) + ".." + Collections.max(distinct);
                } else {
                    List<String> examples = new ArrayList<>();
                    for (int i = 0; i < Math.min(3, distinct.size()); i++) {
                        examples.add("\"" + escapeString(distinct.get(i)) + "\"");
                    }
                    desc = distinct.size() + " values [e.g. " + String.join(", ", examples) + "]";
                }
            }

            String typeDesc = colType;
            if (nullCount > 0) typeDesc += ", nulls: " + nullCount;
            if (missingCount > 0) typeDesc += ", missing: " + missingCount;
            lines.add("- " + col + " (" + typeDesc + "): " + desc);
        }

        return String.join("\n", lines);
    }

    private static String formatNumber(Number num) {
        if (num instanceof Long || num instanceof Integer) {
            return num.toString();
        }
        return formatDouble(num.doubleValue());
    }

    private static String formatDouble(double d) {
        if (d == (long) d) {
            return String.valueOf((long) d);
        }
        return String.valueOf(d);
    }

    private static String escapeString(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static Object getSingle(Object r, List<String> parts) {
        if (r == null || parts.isEmpty()) return r;
        String curr = parts.get(0);
        if (curr.endsWith("[]")) {
            curr = curr.substring(0, curr.length() - 2);
        }
        if (r instanceof Map<?, ?> map) {
            return getSingle(map.get(curr), parts.subList(1, parts.size()));
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private static void explore(Object obj, String prefix, List<String> cols, Set<String> seen) {
        if (obj instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                String k = String.valueOf(entry.getKey());
                String p = prefix.isEmpty() ? k : prefix + "." + k;
                Object v = entry.getValue();
                if (v instanceof Map<?, ?>) {
                    explore(v, p, cols, seen);
                } else if (v instanceof List<?> list) {
                    String listCol = p + "[]";
                    if (!seen.contains(listCol)) {
                        seen.add(listCol);
                        cols.add(listCol);
                    }
                    if (!list.isEmpty() && list.get(0) instanceof Map<?, ?>) {
                        explore(list.get(0), listCol, cols, seen);
                    }
                } else {
                    if (!seen.contains(p)) {
                        seen.add(p);
                        cols.add(p);
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static List<Object> collectSchemaValues(Object r, List<String> parts) {
        if (r == null || parts.isEmpty()) return List.of();
        String curr = parts.get(0);
        List<String> rest = parts.subList(1, parts.size());
        if (curr.endsWith("[]")) {
            String base = curr.substring(0, curr.length() - 2);
            if (r instanceof Map<?, ?> map) {
                Object v = map.get(base);
                if (v instanceof List<?> list) {
                    List<Object> res = new ArrayList<>();
                    for (Object item : list) {
                        res.addAll(!rest.isEmpty() ? collectSchemaValues(item, rest) : Collections.singletonList(item));
                    }
                    return res;
                }
            }
            return List.of();
        } else {
            if (r instanceof Map<?, ?> map) {
                Object val = map.get(curr);
                if (rest.isEmpty()) {
                    return val != null ? List.of(val) : List.of();
                }
                return collectSchemaValues(val, rest);
            }
            return List.of();
        }
    }

    // -----------------------------------------------------------------------
    // Answer Parser
    // -----------------------------------------------------------------------

    private static final Pattern ANSWER_FORMAT =
            Pattern.compile("\\s*(?:Respond|Reply|Answer) (?:with )?only[^.?!]*[.?!]?\\s*$", Pattern.CASE_INSENSITIVE);

    /** The question without a trailing answer-format sentence ("Respond with only the number."): the compute
     *  prompt asks for an expression, and models obey the last instruction they read. */
    public static String questionForCompute(String question) {
        String q = question != null ? question.trim() : "";
        String stripped = ANSWER_FORMAT.matcher(q).replaceFirst("").trim();
        return stripped.isEmpty() ? q : stripped;
    }

    public static String formatRoutingPrompt(String question, Object data) {
        String qStr = questionForCompute(question);
        String card = generateSchemaCard(data);
        return COMPUTE_ROUTING_INSTRUCTION + "\n\n" + card + "\n\nQuestion: " + qStr;
    }

    public static String parseComputeAnswer(String text) {
        if (text == null) return null;
        if (isNeedRows(text)) return null;
        String cleaned = text.trim();

        // 1. Strip markdown code fences
        Matcher fenceM = Pattern.compile("```(?:[a-zA-Z0-9_]*\\n)?([\\s\\S]*?)```").matcher(cleaned);
        if (fenceM.find()) {
            cleaned = fenceM.group(1).trim();
        }

        // 2. Line by line
        for (String rawLine : cleaned.split("\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;

            line = Pattern.compile("^(?:expression|query|answer)\\s*:\\s*", Pattern.CASE_INSENSITIVE).matcher(line).replaceAll("").trim();

            if (line.startsWith("`") && line.endsWith("`") && line.length() >= 2) {
                line = line.substring(1, line.length() - 1).trim();
            }
            if (line.endsWith(".")) {
                line = line.substring(0, line.length() - 1).trim();
            }
            if (line.startsWith("`") && line.endsWith("`") && line.length() >= 2) {
                line = line.substring(1, line.length() - 1).trim();
            }

            if (line.isEmpty()) continue;

            try {
                parseExpression(line);
                return line;
            } catch (Exception ignored) {}
        }
        return null;
    }

    public static String formatComputePrompt(String question, Object data, String view) {
        String qStr = questionForCompute(question);
        if ("schema".equalsIgnoreCase(view) || view == null) {
            String card = generateSchemaCard(data);
            return COMPUTE_INSTRUCTION + "\n\nSchema:\n" + card + "\n\nQuestion: " + qStr;
        } else if ("full".equalsIgnoreCase(view)) {
            String fullDataPrompt = com.jdogo.ai.JDogoAI.formatQueryPrompt("", data);
            String dataBlock = fullDataPrompt.split("\n\nQuestion:")[0].trim();
            return COMPUTE_INSTRUCTION + "\n\n" + dataBlock + "\n\nQuestion: " + qStr;
        }
        throw new IllegalArgumentException("Unknown view: " + view + ". Expected 'schema' or 'full'.");
    }

    // ---------------------------------------------------------------------------------------------
    // Independent check
    //
    // A second, deliberately simple evaluator. It shares only the parser with runCompute: conditions and
    // aggregates are recomputed with plain loops over plain top-level fields. Anything it cannot recompute
    // exactly (nested paths, list fields, group-by, values of mixed types) is "not checked", never "passed".
    // ---------------------------------------------------------------------------------------------

    private static final MathContext EXACT = new MathContext(60);

    /** A number as the decimal it prints as: 0.1 is 0.1, and 1e308 is 10^308 (not the double's binary value). */
    private static BigDecimal asWritten(Number n) {
        if (n instanceof BigDecimal b) return b;
        if (n instanceof BigInteger b) return new BigDecimal(b);
        if (n instanceof Long || n instanceof Integer || n instanceof Short || n instanceof Byte) return BigDecimal.valueOf(n.longValue());
        return new BigDecimal(Double.toString(n.doubleValue()));
    }

    private static BigDecimal asWritten(List<Number> values) {
        BigDecimal total = BigDecimal.ZERO;
        for (Number n : values) total = total.add(asWritten(n));
        return total;
    }

    /**
     * Sum without floating-point drift: each value is added as the decimal it prints as, so 0.1 + 0.2 is 0.3 and
     * whole totals past 2^53 stay exact. The result is a Double when a double holds it exactly, otherwise its decimal
     * digits as a String (for example "10999999999999989"), the same rule as the other SDKs.
     */
    static Object exactSum(List<Number> values) {
        BigDecimal total = asWritten(values);
        double d = total.doubleValue();
        if (Double.isFinite(d) && new BigDecimal(Double.toString(d)).compareTo(total) == 0) return d;
        String text = total.stripTrailingZeros().toPlainString();
        return text.equals("-0") ? "0" : text;
    }

    private static final Pattern WHOLE_TEXT = Pattern.compile("-?\\d+");
    private static final Pattern DECIMAL_TEXT = Pattern.compile("-?\\d+(\\.\\d+)?");

    /** A whole-number result as an exact integer (a double as the integer it prints as), or null. */
    private static BigInteger wholeOf(Object v) {
        if (v instanceof String t) return WHOLE_TEXT.matcher(t).matches() ? new BigInteger(t) : null;
        if (v instanceof BigInteger b) return b;
        if (v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte) return BigInteger.valueOf(((Number) v).longValue());
        if (v instanceof Number n && !(v instanceof Boolean)) {
            double d = n.doubleValue();
            if (!Double.isFinite(d) || d != Math.rint(d)) return null;
            return new BigDecimal(Double.toString(d)).toBigIntegerExact();
        }
        return null;
    }

    /** sum(col) over whole numbers only, recounted exactly; null when some value is not a whole number. */
    private static BigInteger wholeSum(Query q, List<?> rows) {
        if (!(q.agg() instanceof Agg agg) || !"sum".equals(agg.name())) return null;
        BigInteger total = BigInteger.ZERO;
        for (Object r : rows) {
            if (q.cond() != null && !holds(q.cond(), r)) continue;
            Object v = flat(r, agg.path());
            if (v == null) continue;
            if (!(v instanceof Number) || v instanceof Boolean) throw new NotCheckable("non-numeric values");
            if (v instanceof Double d && !Double.isFinite(d)) throw new NotCheckable("value out of range");
            BigInteger w = wholeOf(v);
            if (w == null) return null;
            total = total.add(w);
        }
        return total;
    }

    private static final class NotCheckable extends RuntimeException {
        NotCheckable(String reason) { super(reason, null, false, false); }
    }

    private static Object flat(Object row, List<String> path) {
        if (path == null || path.size() != 1 || !(row instanceof Map<?, ?> m)) throw new NotCheckable("nested path");
        Object v = m.get(path.get(0));
        if (v instanceof Map<?, ?> || v instanceof Collection<?>) throw new NotCheckable("list or object field");
        return v;
    }

    private static boolean sameKind(Object a, Object b) {
        return (a instanceof Number && b instanceof Number) || a.getClass() == b.getClass();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static int order(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) return Double.compare(x.doubleValue(), y.doubleValue());
        if (a instanceof String x && b instanceof String y) return x.compareTo(y);
        throw new NotCheckable("mixed types");
    }

    private static boolean same(Object a, Object b) {
        if (a instanceof Number x && b instanceof Number y) return x.doubleValue() == y.doubleValue();
        return a.equals(b);
    }

    private static boolean holds(Cond c, Object row) {
        if (c instanceof And a) return holds(a.left(), row) && holds(a.right(), row);
        if (c instanceof Or o) return holds(o.left(), row) || holds(o.right(), row);
        if (c instanceof Not n) return !holds(n.inner(), row);
        if (c instanceof IsNull n) return flat(row, n.path()) == null;
        if (c instanceof IsNotNull n) return flat(row, n.path()) != null;
        if (c instanceof IsMissing || c instanceof IsPresent) {
            List<String> path = c instanceof IsMissing m ? m.path() : ((IsPresent) c).path();
            if (path.size() != 1 || !(row instanceof Map<?, ?> rm)) throw new NotCheckable("nested path");
            return c instanceof IsMissing != rm.containsKey(path.get(0));
        }
        if (c instanceof In in) {
            Object v = flat(row, in.path());
            if (v == null) return false;
            for (Object t : in.values()) {
                if (t != null && !sameKind(v, t)) throw new NotCheckable("mixed types");
                if (t != null && same(v, t)) return true;
            }
            return false;
        }
        if (c instanceof Compare cmp) {
            Object v = flat(row, cmp.path()), t = cmp.value();
            String op = cmp.op();
            if (v == null || t == null) {
                if ("=".equals(op)) return v == null && t == null;
                if ("!=".equals(op)) return !(v == null && t == null);
                return false;
            }
            if (!sameKind(v, t) || (v instanceof Boolean && !"=".equals(op) && !"!=".equals(op))) {
                throw new NotCheckable("mixed types");
            }
            return switch (op) {
                case "=" -> same(v, t);
                case "!=" -> !same(v, t);
                case "<" -> order(v, t) < 0;
                case "<=" -> order(v, t) <= 0;
                case ">" -> order(v, t) > 0;
                case ">=" -> order(v, t) >= 0;
                default -> throw new NotCheckable("operator " + op);
            };
        }
        throw new NotCheckable("condition");
    }

    private static Double recompute(Query q, List<?> rows) {
        if (q.agg() instanceof Ratio r) {
            Double num = recompute(r.num(), rows);
            Double den = r.den() != null ? recompute(r.den(), rows) : (double) rows.size();
            if (num == null || den == null || den == 0) throw new NotCheckable("ratio part is not a number");
            return num / den * (r.percent() ? 100 : 1);
        }
        if (!(q.agg() instanceof Agg agg)) throw new NotCheckable("group-by");
        List<Object> matching = new ArrayList<>();
        for (Object r : rows) if (q.cond() == null || holds(q.cond(), r)) matching.add(r);
        if ("count".equals(agg.name())) return (double) matching.size();
        List<Object> values = new ArrayList<>();
        for (Object r : matching) {
            Object v = flat(r, agg.path());
            if (v != null) values.add(v);
        }
        if ("count_distinct".equals(agg.name())) {
            Set<String> keys = new HashSet<>();
            for (Object v : values) keys.add(v instanceof Number n ? "n:" + n.doubleValue() : v.getClass().getSimpleName() + ":" + v);
            return (double) keys.size();
        }
        double[] nums = new double[values.size()];
        for (int i = 0; i < nums.length; i++) {
            if (!(values.get(i) instanceof Number n) || values.get(i) instanceof Boolean) throw new NotCheckable("non-numeric values");
            nums[i] = n.doubleValue();
            if (!Double.isFinite(nums[i])) throw new NotCheckable("value out of range");
        }
        if ("sum".equals(agg.name())) return writtenTotal(values).doubleValue();
        if (nums.length == 0) return null;
        return switch (agg.name()) {
            case "avg" -> writtenTotal(values).divide(BigDecimal.valueOf(nums.length), MathContext.DECIMAL128).doubleValue();
            case "min" -> Arrays.stream(nums).min().getAsDouble();
            case "max" -> Arrays.stream(nums).max().getAsDouble();
            case "median" -> {
                double[] s = nums.clone();
                Arrays.sort(s);
                int m = s.length / 2;
                yield s.length % 2 == 1 ? s[m] : s[m - 1] / 2 + s[m] / 2;
            }
            default -> throw new NotCheckable(agg.name());
        };
    }

    /** The exact total of the values as written (0.001 + 1e14 - 1e14 is 0.001), kept apart from runCompute's sum. */
    private static BigDecimal writtenTotal(List<Object> values) {
        BigDecimal total = BigDecimal.ZERO;
        for (Object v : values) {
            BigDecimal d = v instanceof BigDecimal b ? b
                    : v instanceof BigInteger b ? new BigDecimal(b)
                    : v instanceof Long || v instanceof Integer || v instanceof Short || v instanceof Byte ? BigDecimal.valueOf(((Number) v).longValue())
                    : new BigDecimal(Double.toString(((Number) v).doubleValue()));
            total = total.add(d);
        }
        return total;
    }

    /** min or max over text: recomputed independently of runCompute. */
    private static String verifyText(Query q, List<?> rows, String value) {
        if (!(q.agg() instanceof Agg agg) || !("min".equals(agg.name()) || "max".equals(agg.name()))) {
            return "not checked: non-numeric result";
        }
        List<String> texts = new ArrayList<>();
        for (Object r : rows) {
            if (q.cond() != null && !holds(q.cond(), r)) continue;
            Object v = flat(r, agg.path());
            if (v == null) continue;
            if (!(v instanceof String str)) throw new NotCheckable("mixed types");
            texts.add(str);
        }
        String expected = texts.isEmpty() ? null : "min".equals(agg.name()) ? Collections.min(texts) : Collections.max(texts);
        return value.equals(expected) ? "passed" : "mismatch: compute=" + value + ", recount=" + expected;
    }

    /**
     * Recomputes {@code expr} over {@code data} independently of runCompute.
     *
     * @return "passed", "mismatch: ..." or "not checked: &lt;reason&gt;" (nested paths, list fields, group-by, mixed types)
     */
    public static String verifyResult(String expr, Object data, Object value) {
        Double expected;
        try {
            List<?> rows = data instanceof List<?> l ? l : data instanceof Map<?, ?> m ? List.of(m) : null;
            if (rows == null) return "not checked: data is not a list of records";
            Query q = resolveQuery(parseExpression(expr), rows);
            // a sum of whole numbers is recounted exactly, so a total past 2^53 cannot agree with a rounded one
            BigInteger whole = wholeSum(q, rows);
            if (whole != null) {
                BigInteger got = wholeOf(value);
                return whole.equals(got) ? "passed" : "mismatch: compute=" + value + ", recount=" + whole;
            }
            if (value instanceof String text) {
                if (!DECIMAL_TEXT.matcher(text).matches()) return verifyText(q, rows, text);
                value = Double.parseDouble(text); // an exact decimal total: compared within tolerance below
            }
            expected = recompute(q, rows);
        } catch (NotCheckable e) {
            return "not checked: " + e.getMessage();
        } catch (Exception | StackOverflowError e) {
            return "not checked: " + e.getClass().getSimpleName();
        }
        if (value != null && (!(value instanceof Number) || value instanceof Boolean)) return "not checked: non-numeric result";
        Double actual = value == null ? null : ((Number) value).doubleValue();
        if (actual == null || expected == null) {
            return actual == null && expected == null ? "passed" : "mismatch: compute=" + value + ", recount=" + expected;
        }
        double tol = 1e-9 * Math.max(1.0, Math.max(Math.abs(actual), Math.abs(expected)));
        return Math.abs(actual - expected) <= tol ? "passed" : "mismatch: compute=" + value + ", recount=" + expected;
    }
}
