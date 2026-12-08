package com.schematomcp.codegen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for the {@link Template} engine.
 */
class TemplateTest {

    @Test
    void substitutesVariablesAndRendersMissingKeysAsEmpty() {
        String out = Template.render("Hello {{name}}!{{missing}}", Map.of("name", "Ada"));

        assertThat(out).isEqualTo("Hello Ada!");
    }

    @Test
    void iteratesListSectionsAndLayersItemsOverTheOuterModel() {
        List<Map<String, Object>> users = List.of(
                Map.of("name", "Ada", "role", "admin"),
                Map.of("name", "Grace", "role", "dev"));

        String out = Template.render("{{#users}}{{name}}:{{role}};{{/users}}",
                Map.of("users", users, "role", "outer"));

        assertThat(out).isEqualTo("Ada:admin;Grace:dev;");
    }

    @Test
    void rendersBooleanTrueOnceAndBooleanFalseNotAtAll() {
        assertThat(Template.render("{{#flag}}yes{{/flag}}", Map.of("flag", true)))
                .isEqualTo("yes");
        assertThat(Template.render("{{#flag}}yes{{/flag}}", Map.of("flag", false)))
                .isEmpty();
    }

    @Test
    void rendersNothingForMissingOrEmptyListsAndSupportsNesting() {
        String template = "{{#groups}}<{{title}}>{{#items}}[{{item}}]{{/items}}"
                + "{{^items}}empty{{/items}}</{{title}}>{{/groups}}";
        Map<String, Object> model = Map.of("groups", List.of(
                Map.of("title", "A", "items", List.of(Map.of("item", "x"), Map.of("item", "y"))),
                Map.of("title", "B", "items", List.of())));

        String out = Template.render(template, model);

        assertThat(out).isEqualTo("<A>[x][y]</A><B>empty</B>");
        assertThat(Template.render("{{#items}}x{{/items}}", Map.of())).isEmpty();
        assertThat(Template.render("{{#items}}x{{/items}}", Map.of("items", List.of())))
                .isEmpty();
    }

    @Test
    void invertedSectionsRenderForFalsyValuesOnly() {
        String template = "{{^value}}shown{{/value}}";

        assertThat(Template.render(template, Map.of())).isEqualTo("shown");
        assertThat(Template.render(template, Map.of("value", false))).isEqualTo("shown");
        assertThat(Template.render(template, Map.of("value", List.of()))).isEqualTo("shown");
        assertThat(Template.render("{{^value}}shown{{/value}}",
                new java.util.HashMap<>(Map.of("value", "x")))).isEmpty();
        assertThat(Template.render(template, Map.of("value", true))).isEmpty();
        assertThat(Template.render(template, Map.of("value", List.of("x")))).isEmpty();
    }

    @Test
    void rejectsMalformedTemplates() {
        assertThatThrownBy(() -> Template.render("{{name", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Template.render("{{#a}}x", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Template.render("{{#a}}x{{/b}}", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Template.render("{{/a}}", Map.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
