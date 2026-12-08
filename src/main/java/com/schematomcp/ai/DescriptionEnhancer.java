package com.schematomcp.ai;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.schematomcp.core.CancellationToken;
import com.schematomcp.core.LogLevel;
import com.schematomcp.core.ProgressListener;
import com.schematomcp.core.Stage;
import com.schematomcp.model.ColumnInfo;
import com.schematomcp.model.ForeignKeyInfo;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.TableInfo;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.ToolEdits;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/**
 * Improves tool titles and descriptions with an {@link AiClient} while leaving everything else in
 * the plan untouched.
 *
 * <p>One request is made per table that has at least one enabled tool. Requests run in parallel on
 * virtual threads, with at most {@code maxConcurrent} requests in flight and a 30 second limit per
 * request. The model only sees schema metadata and the current tool texts; row data is never sent.
 * Any failure for a table keeps the deterministic text for that table and is reported as a warning
 * through the {@link ProgressListener}.</p>
 */
public final class DescriptionEnhancer {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long REQUEST_TIMEOUT_SECONDS = 30;
    private static final int TITLE_LIMIT = 60;
    private static final int DESCRIPTION_LIMIT = 400;

    private static final Pattern LINK = Pattern.compile("\\[([^\\]]*)\\]\\([^)]*\\)");
    private static final Pattern STRONG_UNDERSCORE =
            Pattern.compile("(?<!\\w)__([^_]+)__(?!\\w)");
    private static final Pattern EMPHASIS_UNDERSCORE =
            Pattern.compile("(?<!\\w)_([^_]+)_(?!\\w)");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final String SYSTEM_PROMPT = String.join("\n",
            "You improve the titles and descriptions of tools that expose a database table.",
            "Return ONLY strict JSON of the form "
                    + "{\"tools\":[{\"name\":\"...\",\"title\":\"...\",\"description\":\"...\"}]} "
                    + "and nothing else.",
            "Use the exact tool names given to you. Do not add, remove or rename tools.",
            "Never change SQL or parameters and never invent row data.",
            "Keep titles at most 60 characters and descriptions at most 400 characters.",
            "Do not use markdown.");

    private final AiClient client;
    private final int maxConcurrent;

    /**
     * Creates an enhancer.
     *
     * @param client        client used for every request
     * @param maxConcurrent maximum number of requests in flight; values below one are treated as
     *                      one
     * @throws NullPointerException if {@code client} is {@code null}
     */
    public DescriptionEnhancer(AiClient client, int maxConcurrent) {
        this.client = Objects.requireNonNull(client, "client");
        this.maxConcurrent = Math.max(1, maxConcurrent);
    }

    /**
     * Enhances the titles and descriptions of the tools of every table that has at least one
     * enabled tool.
     *
     * @param plan     plan to enhance
     * @param model    schema the plan was built from; may be {@code null}
     * @param listener progress listener; may be {@code null}
     * @param token    cancellation token; may be {@code null}
     * @return the enhanced plan together with the list of actual changes
     * @throws CancellationException when cancellation is observed between tables
     * @throws NullPointerException  if {@code plan} is {@code null}
     */
    public EnhanceResult enhance(ToolPlan plan, SchemaModel model, ProgressListener listener,
                                 CancellationToken token) {
        Objects.requireNonNull(plan, "plan");
        SchemaModel schema = model == null
                ? new SchemaModel("", "", List.of(), List.of()) : model;
        ProgressListener progress = listener == null ? ProgressListener.NOOP : listener;
        CancellationToken cancel = token == null ? new CancellationToken() : token;
        cancel.throwIfCancelled();

        List<TableJob> jobs = jobs(plan, schema);
        if (jobs.isEmpty()) {
            return new EnhanceResult(plan, List.of(), 0, 0);
        }

        Map<String, EnhancedText> enhancements = new HashMap<>();
        int succeeded = 0;
        int failed = 0;
        Semaphore permits = new Semaphore(maxConcurrent);
        ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
        try {
            CompletionService<TableOutcome> completion = new ExecutorCompletionService<>(executor);
            for (TableJob job : jobs) {
                cancel.throwIfCancelled();
                completion.submit(() -> runJob(job, permits, cancel));
            }
            for (int i = 0; i < jobs.size(); i++) {
                cancel.throwIfCancelled();
                TableOutcome outcome = await(completion);
                if (outcome.ok()) {
                    succeeded++;
                    enhancements.putAll(outcome.enhancements());
                } else {
                    failed++;
                    progress.log(LogLevel.WARN, "AI enhancement failed for table "
                            + outcome.table() + ": " + message(outcome.error()));
                }
                progress.unitCompleted(Stage.ENHANCE, outcome.table());
            }
        } finally {
            executor.shutdownNow();
        }

        cancel.throwIfCancelled();
        List<ToolDef> originalTools = plan.tools();
        List<ToolDef> updated = new ArrayList<>(originalTools.size());
        List<Change> changes = new ArrayList<>();
        for (ToolDef tool : originalTools) {
            String title = tool.title();
            String description = tool.description();
            EnhancedText enhanced = enhancements.get(tool.name());
            if (enhanced != null) {
                if (enhanced.title() != null) {
                    title = enhanced.title();
                }
                if (enhanced.description() != null) {
                    description = enhanced.description();
                }
            }
            if (Objects.equals(title, tool.title())
                    && Objects.equals(description, tool.description())) {
                updated.add(tool);
            } else {
                updated.add(ToolEdits.describe(tool, title, description));
                changes.add(new Change(tool.name(), tool.title(), title,
                        tool.description(), description));
            }
        }
        return new EnhanceResult(ToolEdits.replaceAll(plan, updated), changes, succeeded, failed);
    }

    private TableOutcome runJob(TableJob job, Semaphore permits, CancellationToken token) {
        boolean acquired = false;
        try {
            token.throwIfCancelled();
            permits.acquire();
            acquired = true;
            token.throwIfCancelled();
            CompletableFuture<String> answer = client.complete(SYSTEM_PROMPT, userPrompt(job));
            if (answer == null) {
                throw new IllegalStateException("AI client returned no future");
            }
            String text;
            try {
                text = answer.get(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                answer.cancel(true);
                throw e;
            } catch (ExecutionException e) {
                Throwable cause = e.getCause();
                if (cause instanceof CancellationException cancellation) {
                    throw cancellation;
                }
                throw e;
            }
            return TableOutcome.success(job.name(), parse(text, job));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return TableOutcome.failure(job.name(), new CancellationException("Interrupted"));
        } catch (CancellationException e) {
            throw e;
        } catch (Exception e) {
            return TableOutcome.failure(job.name(), e);
        } finally {
            if (acquired) {
                permits.release();
            }
        }
    }

    private static TableOutcome await(CompletionService<TableOutcome> completion) {
        try {
            return completion.take().get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new CancellationException("Interrupted");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof CancellationException cancellation) {
                throw cancellation;
            }
            throw new IllegalStateException("AI enhancement failed", cause);
        }
    }

    private static Map<String, EnhancedText> parse(String answer, TableJob job) {
        JsonNode root;
        try {
            root = MAPPER.readTree(extractJson(answer));
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("AI answer was not valid JSON");
        }
        if (root == null) {
            throw new IllegalArgumentException("AI answer was empty");
        }
        JsonNode tools = root.path("tools");
        if (!tools.isArray()) {
            throw new IllegalArgumentException("AI answer did not contain a tools array");
        }
        Set<String> names = job.toolNames();
        Map<String, EnhancedText> result = new HashMap<>();
        for (JsonNode entry : tools) {
            String name = text(entry, "name");
            if (name == null || !names.contains(name)) {
                continue;
            }
            result.put(name, new EnhancedText(
                    sanitizeTitle(text(entry, "title")),
                    sanitizeDescription(text(entry, "description"))));
        }
        return result;
    }

    private static String extractJson(String answer) {
        if (answer == null) {
            return "";
        }
        String text = answer.trim();
        if (text.startsWith("```")) {
            int firstNewline = text.indexOf('\n');
            text = firstNewline >= 0 ? text.substring(firstNewline + 1) : text.substring(3);
            int closing = text.lastIndexOf("```");
            if (closing >= 0) {
                text = text.substring(0, closing);
            }
            text = text.trim();
        }
        int start = text.indexOf('{');
        int end = text.lastIndexOf('}');
        if (start >= 0 && end > start) {
            return text.substring(start, end + 1);
        }
        return text;
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        if (value == null || value.isNull()) {
            return null;
        }
        return value.asText();
    }

    private static String sanitizeTitle(String raw) {
        String text = sanitize(raw);
        return text == null ? null : truncate(text, TITLE_LIMIT);
    }

    private static String sanitizeDescription(String raw) {
        String text = sanitize(raw);
        return text == null ? null : truncate(text, DESCRIPTION_LIMIT);
    }

    private static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String text = LINK.matcher(raw).replaceAll("$1");
        text = text.replace("`", "").replace("*", "").replace("#", "");
        text = STRONG_UNDERSCORE.matcher(text).replaceAll("$1");
        text = EMPHASIS_UNDERSCORE.matcher(text).replaceAll("$1");
        text = WHITESPACE.matcher(text).replaceAll(" ").trim();
        return text.isBlank() ? null : text;
    }

    private static String truncate(String text, int limit) {
        if (text.length() <= limit) {
            return text;
        }
        String cut = text.substring(0, limit);
        int space = cut.lastIndexOf(' ');
        if (space > 0) {
            cut = cut.substring(0, space);
        }
        return cut.trim();
    }

    private static List<TableJob> jobs(ToolPlan plan, SchemaModel model) {
        Map<String, List<ToolDef>> byTable = new LinkedHashMap<>();
        Set<String> enabledTables = new HashSet<>();
        List<ToolDef> tools = plan.tools();
        for (ToolDef tool : tools) {
            byTable.computeIfAbsent(tool.table(), key -> new ArrayList<>()).add(tool);
            if (tool.enabled()) {
                enabledTables.add(tool.table());
            }
        }
        Map<String, TableInfo> tables = new HashMap<>();
        for (TableInfo table : model.tables()) {
            tables.put(table.name(), table);
        }
        List<TableJob> jobs = new ArrayList<>();
        for (Map.Entry<String, List<ToolDef>> entry : byTable.entrySet()) {
            String name = entry.getKey();
            if (!enabledTables.contains(name)) {
                continue;
            }
            List<ForeignKeyInfo> keys = new ArrayList<>();
            for (ForeignKeyInfo key : model.foreignKeys()) {
                if (Objects.equals(key.fromTable(), name) || Objects.equals(key.toTable(), name)) {
                    keys.add(key);
                }
            }
            jobs.add(new TableJob(name, tables.get(name), List.copyOf(entry.getValue()), keys));
        }
        return jobs;
    }

    private static String userPrompt(TableJob job) {
        StringBuilder prompt = new StringBuilder();
        prompt.append("Table: ").append(job.name()).append('\n');
        TableInfo table = job.table();
        if (table != null) {
            if (table.comment() != null && !table.comment().isBlank()) {
                prompt.append("Table comment: ").append(table.comment()).append('\n');
            }
            prompt.append("Columns:\n");
            for (ColumnInfo column : table.columns()) {
                prompt.append("- ").append(column.name()).append(": ").append(column.pgType());
                prompt.append(column.nullable() ? ", nullable" : ", not null");
                if (column.comment() != null && !column.comment().isBlank()) {
                    prompt.append(" (comment: ").append(column.comment()).append(')');
                }
                if (!column.enumValues().isEmpty()) {
                    prompt.append(" (allowed values: ")
                            .append(String.join(", ", column.enumValues())).append(')');
                }
                prompt.append('\n');
            }
        }
        if (!job.foreignKeys().isEmpty()) {
            prompt.append("Foreign keys:\n");
            for (ForeignKeyInfo key : job.foreignKeys()) {
                prompt.append("- ").append(key.fromTable()).append('(')
                        .append(String.join(", ", key.fromColumns())).append(") -> ")
                        .append(key.toTable()).append('(')
                        .append(String.join(", ", key.toColumns())).append(")\n");
            }
        }
        prompt.append("Tools:\n");
        for (ToolDef tool : job.tools()) {
            prompt.append("- name: ").append(tool.name()).append('\n');
            prompt.append("  title: ").append(tool.title()).append('\n');
            prompt.append("  description: ").append(tool.description()).append('\n');
        }
        return prompt.toString();
    }

    private static String message(Throwable error) {
        if (error == null) {
            return "unknown error";
        }
        String message = error.getMessage();
        return message == null || message.isBlank()
                ? error.getClass().getSimpleName() : message;
    }

    private record TableJob(String name, TableInfo table, List<ToolDef> tools,
                            List<ForeignKeyInfo> foreignKeys) {

        Set<String> toolNames() {
            Set<String> names = new HashSet<>();
            for (ToolDef tool : tools) {
                names.add(tool.name());
            }
            return names;
        }
    }

    private record EnhancedText(String title, String description) {
    }

    private record TableOutcome(String table, Map<String, EnhancedText> enhancements,
                                Throwable error) {

        static TableOutcome success(String table, Map<String, EnhancedText> enhancements) {
            return new TableOutcome(table, enhancements, null);
        }

        static TableOutcome failure(String table, Throwable error) {
            return new TableOutcome(table, Map.of(), error);
        }

        boolean ok() {
            return error == null;
        }
    }
}
