package com.bw.pdfixit.template;

import com.bw.pdfixit.DocumentTypes;
import com.bw.pdfixit.template.model.Layout;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

class TemplateCheckTest {

    @TempDir
    Path tmp;

    @Test
    void test_defaultLayoutFits() throws Exception {
        List<Problem> problems = TemplateCheck.check(TestTemplates.letterhead(false), DocumentTypes.INVOICE.layout(Layout.Form.B));
        Assertions.assertTrue(problems.isEmpty(), problems.toString());
        problems = TemplateCheck.check(TestTemplates.letterhead(false), DocumentTypes.INVOICE.layout(Layout.Form.A));
        Assertions.assertFalse(TemplateCheck.hasErrors(problems), problems.toString());
    }
}
