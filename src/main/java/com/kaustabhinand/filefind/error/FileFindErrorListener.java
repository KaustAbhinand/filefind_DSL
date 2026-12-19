package com.kaustabhinand.filefind.error;

import org.antlr.v4.runtime.*;
import org.antlr.v4.runtime.misc.Interval;
import org.antlr.v4.runtime.misc.IntervalSet;

import java.util.ArrayList;
import java.util.List;

/**
 * Replaces ANTLR's default console listener. Throws a FileFindException
 * with a readable message and a caret pointing at the problem.
 */
public class FileFindErrorListener extends BaseErrorListener {
    private final String query;

    public FileFindErrorListener(String query) {
        this.query = query;
    }

    @Override
    public void syntaxError(Recognizer<?, ?> recognizer, Object offendingSymbol,
                            int line, int col, String msg, RecognitionException e) {
        String problem;

        if (recognizer instanceof Lexer lexer) {
            CharStream cs = lexer.getInputStream();
            String bad = cs.getText(Interval.of(lexer._tokenStartCharIndex, cs.index()));
            if (bad.startsWith("'")) {
                problem = "Unterminated string: missing closing ' after " + bad;
            } else {
                problem = "Unexpected character(s) '" + bad + "'";
            }
        } else if (recognizer instanceof Parser parser) {
            Token t = (Token) offendingSymbol;
            String found = t.getType() == Token.EOF ? "end of query" : "'" + t.getText() + "'";
            String expected = describe(parser.getExpectedTokens(), parser.getVocabulary());
            problem = "Unexpected " + found + (expected.isEmpty() ? "" : ", expected " + expected);
        } else {
            problem = msg;
        }

        throw new FileFindException(format(problem, line, col));
    }

    private String format(String problem, int line, int col) {
        String[] lines = query.split("\n", -1);
        String src = (line - 1 < lines.length) ? lines[line - 1] : "";
        return "Syntax error at line " + line + ", column " + (col + 1) + ": " + problem
                + "\n  " + src
                + "\n  " + " ".repeat(Math.max(0, col)) + "^";
    }

    private static String describe(IntervalSet tokens, Vocabulary vocab) {
        List<String> names = new ArrayList<>();
        for (int type : tokens.toList()) {
            String name = switch (vocab.getSymbolicName(type) == null ? "" : vocab.getSymbolicName(type)) {
                case "STRING" -> "a quoted string like 'C:\\Users'";
                case "NUMBER" -> "a number";
                case "BAREWORD" -> "a word";
                default -> vocab.getDisplayName(type).replace("<EOF>", "end of query");
            };
            if (!names.contains(name)) names.add(name);
        }
        if (names.size() > 6) {
            names = new ArrayList<>(names.subList(0, 6));
            names.add("...");
        }
        return String.join(", ", names);
    }
}