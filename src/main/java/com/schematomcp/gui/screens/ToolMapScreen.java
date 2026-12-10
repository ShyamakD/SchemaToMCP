package com.schematomcp.gui.screens;

import com.schematomcp.ai.AiConfig;
import com.schematomcp.ai.EnhanceResult;
import com.schematomcp.core.OutputOptions;
import com.schematomcp.drift.DriftReport;
import com.schematomcp.gui.WizardScreen;
import com.schematomcp.gui.WizardState;
import com.schematomcp.gui.diagram.MermaidView;
import com.schematomcp.gui.diagram.ToolDiagramBuilder;
import com.schematomcp.model.SchemaModel;
import com.schematomcp.model.ToolDef;
import com.schematomcp.model.ToolPlan;
import com.schematomcp.plan.ToolEdits;
import java.util.Optional;
import java.util.Set;
import javafx.animation.PauseTransition;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ChangeListener;
import javafx.beans.value.ObservableBooleanValue;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressIndicator;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Separator;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Tool Map screen: review and edit planned tools and choose output options.
 *
 * <p>The left side lists tools with a table filter, the centre shows a live Mermaid flowchart of
 * enabled tools, and the right side edits the selected tool plus the output options. Every valid
 * edit is written immediately to the shared {@link WizardState#plan()}.</p>
 */
public final class ToolMapScreen implements WizardScreen {

    private final BorderPane root = new BorderPane();
    private final ToolTableView toolView = new ToolTableView();
    private final MermaidView diagram = new MermaidView();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(300));
    private final SimpleBooleanProperty valid = new SimpleBooleanProperty(false);
    private final OutputOptionsForm outputForm = new OutputOptionsForm();
    private final ToolDetailsPanel details;
    private final Optional<AiConfig> aiConfig = AiConfig.fromEnv();
    private final Button aiButton = new Button("Improve descriptions with AI");
    private final ProgressIndicator aiProgress = new ProgressIndicator();
    private final DriftNotice driftNotice = new DriftNotice();
    private final ChangeListener<Number> liveListener = (obs, oldValue, newValue) ->
            refreshFromLiveState();

    private WizardState state;
    private ToolPlan currentPlan;
    private ToolPlan defaultPlan;
    private int selectedPlanIndex = -1;

    /**
     * Creates the Tool Map screen.
     */
    public ToolMapScreen() {
        details = new ToolDetailsPanel(new DetailsHost());
        toolView.setListener(new ToolViewListener());
        buildUi();
        debounce.setOnFinished(event -> renderDiagram());
        outputForm.setOnChanged(this::updateValidity);
    }

    @Override
    public String title() {
        return "Tool Map";
    }

    @Override
    public Node content() {
        return root;
    }

    @Override
    public ObservableBooleanValue valid() {
        return valid;
    }

    @Override
    public void onEnter(WizardState state) {
        if (this.state != state) {
            if (this.state != null) {
                this.state.liveRevision().removeListener(liveListener);
            }
            state.liveRevision().addListener(liveListener);
        }
        this.state = state;
        ToolPlan existing = state.plan().get();
        ToolPlan fresh = ToolMapDefaults.planFor(state, existing);
        boolean restoring = state.restore().get() != null;
        ToolPlan plan = restoring
                ? RestoreNotice.applyRestore(state, fresh)
                : (existing != null ? existing : fresh);
        if (!restoring && existing == null && fresh != null) {
            state.plan().set(fresh);
        }
        currentPlan = plan;
        defaultPlan = fresh;
        selectedPlanIndex = plan != null && !plan.tools().isEmpty() ? 0 : -1;
        toolView.update(plan, selectedPlanIndex);
        aiButton.setDisable(aiConfig.isEmpty() || plan == null);

        OutputOptions existingOutput = state.output().get();
        if (existingOutput != null) {
            outputForm.setOptions(existingOutput);
        } else {
            outputForm.setDefaults(ToolMapDefaults.serverName(plan), ToolMapDefaults.javaPackage(plan),
                    "com.example", "", false);
        }
        DriftReport drift = state.drift().get();
        boolean hasDrift = drift != null && drift.hasDrift();
        driftNotice.show(restoring || hasDrift ? state.notice().get() : null, drift);
        updateValidity();
        scheduleRender();
    }

    @Override
    public javafx.concurrent.Task<Void> onNext(WizardState state) {
        if (state != null) {
            state.output().set(outputForm.toOptions());
        }
        return null;
    }

    private void buildUi() {
        BorderPane.setMargin(driftNotice.node(), new Insets(0, 0, 8, 0));
        root.setTop(driftNotice.node());
        SplitPane split = new SplitPane(toolView, buildCenter(), buildRight());
        split.setDividerPositions(0.46, 0.72);
        root.setCenter(split);
    }

    private Node buildCenter() {
        Label heading = new Label("Tool diagram");
        heading.getStyleClass().add("section-title");
        Button zoomIn = new Button("Zoom in");
        Button zoomOut = new Button("Zoom out");
        Button fit = new Button("Fit");
        zoomIn.getStyleClass().add("secondary");
        zoomOut.getStyleClass().add("secondary");
        fit.getStyleClass().add("secondary");
        aiButton.getStyleClass().add("secondary");
        zoomIn.setOnAction(event -> diagram.zoomIn());
        zoomOut.setOnAction(event -> diagram.zoomOut());
        fit.setOnAction(event -> diagram.fit());
        aiButton.setTooltip(new Tooltip(aiConfig.isPresent()
                ? "Improve tool titles and descriptions with AI"
                : "Set AI_BASE_URL, AI_API_KEY and AI_MODEL to enable"));
        aiButton.setDisable(aiConfig.isEmpty());
        aiButton.setOnAction(event -> startAiEnhancement());
        aiProgress.setVisible(false); aiProgress.setManaged(false);
        FlowPane controls = new FlowPane(8, 8, zoomIn, zoomOut, fit, aiButton, aiProgress);
        controls.setAlignment(Pos.CENTER_LEFT);
        BorderPane pane = new BorderPane();
        pane.setTop(new VBox(12, heading, controls));
        BorderPane.setMargin(pane.getTop(), new Insets(0, 0, 8, 0));
        pane.setCenter(diagram);
        return pane;
    }

    private Node buildRight() {
        VBox content = new VBox(12, details, new Separator(), outputForm);
        ScrollPane scroll = new ScrollPane(content);
        scroll.setFitToWidth(true);
        scroll.setMinWidth(340);
        return scroll;
    }
    private void toggleEnabled(ToolDef tool, boolean enabled) {
        int planIndex = planIndexOf(tool);
        if (planIndex >= 0 && currentPlan != null) {
            applyPlan(ToolEdits.replace(currentPlan, planIndex, ToolEdits.enable(tool, enabled)));
        }
    }
    private void applyPlan(ToolPlan updated) {
        currentPlan = updated;
        if (state != null) {
            state.plan().set(updated);
        }
        updateValidity();
        toolView.update(updated, selectedPlanIndex);
        scheduleRender();
    }

    private void refreshFromLiveState() {
        if (state == null || root.getScene() == null || !root.isVisible()) {
            return;
        }
        ToolPlan plan = state.plan().get();
        if (plan == null) {
            return;
        }
        String keepName = null;
        if (currentPlan != null && selectedPlanIndex >= 0
                && selectedPlanIndex < currentPlan.tools().size()) {
            keepName = currentPlan.tools().get(selectedPlanIndex).name();
        }
        currentPlan = plan;
        selectedPlanIndex = toolIndex(plan, keepName);
        toolView.update(plan, selectedPlanIndex);
        if (selectedPlanIndex >= 0 && selectedPlanIndex < plan.tools().size()) {
            details.setTool(selectedPlanIndex, plan.tools().get(selectedPlanIndex));
        } else {
            details.setTool(-1, null);
        }
        aiButton.setDisable(aiConfig.isEmpty() || plan == null);
        updateValidity();
        debounce.stop();
        renderDiagram();
        driftNotice.show(state.notice().get(), state.drift().get());
    }

    private int toolIndex(ToolPlan plan, String keepName) {
        if (keepName != null) {
            for (int i = 0; i < plan.tools().size(); i++) {
                if (keepName.equals(plan.tools().get(i).name())) {
                    return i;
                }
            }
        }
        if (selectedPlanIndex >= 0 && selectedPlanIndex < plan.tools().size()) {
            return selectedPlanIndex;
        }
        return plan.tools().isEmpty() ? -1 : 0;
    }
    private void startAiEnhancement() {
        AiConfig config = aiConfig.orElse(null);
        SchemaModel model = state == null ? null : state.model().get();
        if (aiButton.isDisabled() || config == null || model == null || currentPlan == null) {
            return;
        }
        aiButton.setDisable(true);
        aiProgress.setVisible(true); aiProgress.setManaged(true);
        AiDiffDialog.enhance(config, currentPlan, model, state.executor(), aiProgress,
                this::finishAiEnhancement);
    }
    private void finishAiEnhancement(EnhanceResult result) {
        aiProgress.setVisible(false); aiProgress.setManaged(false);
        aiButton.setDisable(aiConfig.isEmpty() || currentPlan == null);
        if (result == null) { return; }
        Window owner = aiButton.getScene() == null ? null : aiButton.getScene().getWindow();
        new AiDiffDialog(owner, result,
                changes -> applyPlan(AiDiffDialog.apply(currentPlan, changes))).showAndWait();
    }

    private void updateValidity() {
        boolean planValid = currentPlan != null && ToolEdits.planErrors(currentPlan).isEmpty();
        valid.set(planValid && outputForm.isComplete());
    }

    private void scheduleRender() {
        debounce.stop();
        debounce.playFromStart();
    }

    private void renderDiagram() {
        if (currentPlan == null) {
            diagram.render("flowchart LR\n    server[\"\"]");
        } else {
            diagram.render(ToolDiagramBuilder.build(currentPlan));
        }
    }

    private int planIndexOf(ToolDef target) {
        if (target == null || currentPlan == null) {
            return -1;
        }
        for (int i = 0; i < currentPlan.tools().size(); i++) {
            if (currentPlan.tools().get(i) == target) {
                return i;
            }
        }
        return currentPlan.tools().indexOf(target);
    }

    private final class ToolViewListener implements ToolTableView.Listener {

        @Override
        public void toolSelected(ToolDef tool) {
            selectedPlanIndex = toolView.selectedPlanIndex();
            details.setTool(selectedPlanIndex, tool);
        }

        @Override
        public void enabledToggled(ToolDef tool, boolean enabled) {
            toggleEnabled(tool, enabled);
        }

        @Override
        public void bulkEnabled(Set<String> names, boolean enabled) {
            applyPlan(ToolEdits.enableMany(currentPlan, names, enabled));
        }

        @Override
        public void bulkOnly(Set<String> names) {
            applyPlan(ToolEdits.enableOnly(currentPlan, names));
        }
    }

    private final class DetailsHost implements ToolDetailsPanel.Host {

        @Override
        public Optional<String> validateName(int index, String candidate) {
            if (currentPlan == null) {
                return Optional.of("No tool plan is available.");
            }
            return ToolEdits.nameError(candidate, currentPlan.tools(), index);
        }

        @Override
        public void applyTool(int index, ToolDef updated) {
            if (currentPlan == null || index < 0 || index >= currentPlan.tools().size()) {
                return;
            }
            applyPlan(ToolEdits.replace(currentPlan, index, updated));
        }

        @Override
        public ToolDef resetTool(int index) {
            if (defaultPlan == null || index < 0 || index >= defaultPlan.tools().size()) {
                return null;
            }
            ToolDef restored = defaultPlan.tools().get(index);
            if (currentPlan != null && index < currentPlan.tools().size()) {
                applyPlan(ToolEdits.replace(currentPlan, index, restored));
            }
            return restored;
        }

        @Override
        public SchemaModel schemaModel() {
            return state == null ? null : state.model().get();
        }
    }
}
