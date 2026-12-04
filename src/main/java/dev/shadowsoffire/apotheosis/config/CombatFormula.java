package dev.shadowsoffire.apotheosis.config;

import java.math.BigDecimal;

import dev.shadowsoffire.apothic_attributes.repack.evalex.Expression;

/** A configured EvalEx expression. The evaluator caches its parse and has mutable variable bindings. */
public final class CombatFormula {
    private final Expression expression;
    private final String[] variables;
    private boolean reportedFailure;

    private CombatFormula(String source, String[] variables) {
        this.expression = new Expression(source);
        this.variables = variables;
    }

    static CombatFormula compile(String field, String source, String... variables) {
        if (source == null) throw new IllegalArgumentException(field + " must be a string");
        if (source.isBlank()) return null;
        try {
            CombatFormula formula = new CombatFormula(source, variables);
            formula.expression.validate(variables);
            return formula;
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException(field + ": " + ex.getMessage(), ex);
        }
    }

    private float evaluate(float[] values) {
        for (int i = 0; i < variables.length; i++) {
            expression.setVariable(variables[i], BigDecimal.valueOf(values[i]));
        }
        float result = expression.eval().floatValue();
        if (!Float.isFinite(result)) throw new ArithmeticException("Non-finite formula result");
        return result;
    }

    public synchronized float evaluateOr(float fallback, float... values) {
        try {
            return evaluate(values);
        } catch (RuntimeException ex) {
            if (!reportedFailure) {
                System.getLogger(CombatFormula.class.getName()).log(System.Logger.Level.WARNING,
                    "Combat expression failed for these inputs. Using the built-in rule for this hit.", ex);
                reportedFailure = true;
            }
            return fallback;
        }
    }
}
