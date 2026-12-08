package com.schematomcp.plan;

import com.schematomcp.model.ColumnInfo;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Builds deterministic titles, descriptions and parameter descriptions for planned tools.
 *
 * <p>All text is derived only from the schema metadata so that planning stays pure and
 * reproducible. Wording follows section 9.3 of the specification.</p>
 */
final class DescriptionBuilder {

    private DescriptionBuilder() {
    }

    /**
     * Returns the title for a {@code GET_BY_PK} tool, e.g. {@code Get customer by id}.
     *
     * @param entity    singular entity name
     * @param pkColumns primary key columns in key order
     * @return human readable title
     */
    static String getByPkTitle(String entity, List<String> pkColumns) {
        return "Get " + words(entity) + " by " + joinWords(pkColumns);
    }

    /**
     * Returns the description for a {@code GET_BY_PK} tool.
     *
     * @param entity          singular entity name
     * @param pkColumns       primary key columns in key order
     * @param exposedColumns  columns returned by the query
     * @param tableComment    table comment, may be {@code null}
     * @return deterministic description
     */
    static String getByPkDescription(String entity, List<String> pkColumns,
                                     List<String> exposedColumns, String tableComment) {
        return "Get one " + words(entity) + " by its " + joinWords(pkColumns)
                + ". Returns all exposed columns: " + String.join(", ", exposedColumns)
                + ". Returns an error if no row matches." + commentSuffix(tableComment);
    }

    /**
     * Returns the title for a {@code GET_BY_UNIQUE} tool.
     *
     * @param entity singular entity name
     * @param column unique column name
     * @return human readable title
     */
    static String getByUniqueTitle(String entity, String column) {
        return "Get " + words(entity) + " by " + words(column);
    }

    /**
     * Returns the description for a {@code GET_BY_UNIQUE} tool.
     *
     * @param entity         singular entity name
     * @param column         unique column name
     * @param exposedColumns columns returned by the query
     * @return deterministic description
     */
    static String getByUniqueDescription(String entity, String column,
                                         List<String> exposedColumns) {
        return "Get one " + words(entity) + " by its " + words(column)
                + ". Returns all exposed columns: " + String.join(", ", exposedColumns)
                + ". Returns an error if no row matches.";
    }

    /**
     * Returns the title for a {@code LIST} tool.
     *
     * @param plural plural table name
     * @return human readable title
     */
    static String listTitle(String plural) {
        return "List " + words(plural);
    }

    /**
     * Returns the description for a {@code LIST} tool.
     *
     * @param plural       plural table name
     * @param orderColumns columns used by the {@code ORDER BY} clause
     * @return deterministic description
     */
    static String listDescription(String plural, List<String> orderColumns) {
        String order = orderColumns.isEmpty() ? "the natural table order" : joinWords(orderColumns);
        return "List " + words(plural)
                + " with pagination (limit default 25, max 100). Ordered by " + order + ".";
    }

    /**
     * Returns the title for a {@code LIST_BY_FK} tool.
     *
     * @param plural    plural table name
     * @param fkColumns foreign key columns used as filters
     * @return human readable title
     */
    static String listByFkTitle(String plural, List<String> fkColumns) {
        return "List " + words(plural) + " by " + joinWords(fkColumns);
    }

    /**
     * Returns the description for a {@code LIST_BY_FK} tool.
     *
     * @param plural       plural table name
     * @param parentEntity singular name of the referenced parent table
     * @param fkColumns    foreign key columns used as filters
     * @return deterministic description
     */
    static String listByFkDescription(String plural, String parentEntity, List<String> fkColumns) {
        return "List " + words(plural) + " that belong to a given " + words(parentEntity)
                + ", filtered by " + joinWords(fkColumns) + ". Use get_" + parentEntity
                + "_by_id first if you only have other details.";
    }

    /**
     * Returns the title for a {@code LIST_BY_COLUMN} tool.
     *
     * @param plural plural table name
     * @param column filtered column name
     * @return human readable title
     */
    static String listByColumnTitle(String plural, String column) {
        return "List " + words(plural) + " by " + words(column);
    }

    /**
     * Returns the description for a {@code LIST_BY_COLUMN} tool.
     *
     * <p>Enum columns append the list of allowed values.</p>
     *
     * @param plural plural table name
     * @param column filtered column
     * @return deterministic description
     */
    static String listByColumnDescription(String plural, ColumnInfo column) {
        String text = "List " + words(plural) + " where " + words(column.name())
                + " equals the given value.";
        if (!column.enumValues().isEmpty()) {
            text += " Allowed values: " + String.join(", ", column.enumValues()) + ".";
        }
        return text;
    }

    /**
     * Returns the description of a filter parameter.
     *
     * @param column the parameter column
     * @param entity singular entity name of the owning table
     * @return the column comment when present, otherwise a generated description
     */
    static String paramDescription(ColumnInfo column, String entity) {
        String comment = column.comment();
        if (comment != null && !comment.isBlank()) {
            return comment;
        }
        return capitalizedWords(column.name()) + " of the " + words(entity) + ".";
    }

    private static String words(String snake) {
        return NamingStrategy.words(snake);
    }

    private static String joinWords(List<String> columns) {
        return columns.stream().map(NamingStrategy::words).collect(Collectors.joining(" and "));
    }

    private static String capitalizedWords(String snake) {
        String text = NamingStrategy.words(snake);
        if (text.isEmpty()) {
            return text;
        }
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    private static String commentSuffix(String tableComment) {
        if (tableComment == null || tableComment.isBlank()) {
            return "";
        }
        return " " + tableComment;
    }
}
