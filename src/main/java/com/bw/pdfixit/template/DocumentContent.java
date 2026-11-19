package com.bw.pdfixit.template;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What the engine prints, already formatted in the printed language: the values of the fields by their id, and the
 * parts that lay themselves out. Made by the code of a kind of document.
 */
public class DocumentContent {

    /**
     * A message about a field of the layout, e.g. why it has no value. It is reported only if the layout has the
     * field.
     *
     * @param field  The id of the field.
     * @param unless The id of another field: not reported if the layout has it. Null for none.
     */
    public record Note(String field, String unless, Problem problem) {
    }

    /**
     * The values by field id; a missing or blank value is not printed.
     */
    public final Map<String, String> values = new HashMap<>();

    /**
     * The dates by field id, to print them in another format in a text of the layout (see {@link TextTemplate}). Only
     * those that are in {@link #values}, too.
     */
    public final Map<String, LocalDate> dates = new HashMap<>();

    /**
     * The amounts by field id, to print them in another format in a text of the layout.
     */
    public final Map<String, BigDecimal> amounts = new HashMap<>();

    /**
     * The parts that lay themselves out, by field id: the fields of the kind
     * {@link com.bw.pdfixit.template.model.FieldDef.Kind#TABLE}.
     */
    public final Map<String, FlowBlock> blocks = new HashMap<>();

    public final List<Note> notes = new ArrayList<>();
}
