package com.bw.pdfixit.template;

import java.io.IOException;

/**
 * A part of the body that the content lays out itself, e.g. a table: the value of a field of the kind
 * {@link com.bw.pdfixit.template.model.FieldDef.Kind#TABLE}, see {@link DocumentContent#blocks}. It cuts itself into
 * units ({@link FlowUnit}); the engine puts them on the pages.
 */
public interface FlowBlock {

    /**
     * True if there is nothing to print: the part is left out.
     */
    boolean isEmpty();

    /**
     * Makes the units of the block, see {@link FlowContext#add()}.
     */
    void build(FlowContext context) throws IOException;
}
