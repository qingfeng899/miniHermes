package com.skcto.hermes.bean;

import java.util.ArrayList;
import java.util.List;

/** Versioned, derived conversation state. The canonical transcript remains authoritative. */
public class ContextCheckpoint {
    public static final int CURRENT_SCHEMA_VERSION = 1;

    private int schemaVersion = CURRENT_SCHEMA_VERSION;
    private String coveredThroughMessageId;
    private String sourceDigest;
    private int estimatedTokens;
    private long createdAt = System.currentTimeMillis();
    private String goal = "";
    private List<String> facts = new ArrayList<>();
    private List<String> decisions = new ArrayList<>();
    private List<String> constraints = new ArrayList<>();
    private List<String> completedActions = new ArrayList<>();
    private List<String> openQuestions = new ArrayList<>();
    private List<String> userPreferences = new ArrayList<>();
    private List<String> importantToolResults = new ArrayList<>();

    public boolean hasContent() {
        return !(goal == null || goal.isBlank()) || !facts.isEmpty() || !decisions.isEmpty()
                || !constraints.isEmpty() || !completedActions.isEmpty() || !openQuestions.isEmpty()
                || !userPreferences.isEmpty() || !importantToolResults.isEmpty();
    }

    public String toContextBlock() {
        StringBuilder out = new StringBuilder("<conversation_checkpoint version=\"")
                .append(schemaVersion).append("\">\n");
        appendValue(out, "goal", goal);
        appendList(out, "facts", facts);
        appendList(out, "decisions", decisions);
        appendList(out, "constraints", constraints);
        appendList(out, "completed_actions", completedActions);
        appendList(out, "open_questions", openQuestions);
        appendList(out, "user_preferences", userPreferences);
        appendList(out, "important_tool_results", importantToolResults);
        return out.append("</conversation_checkpoint>").toString();
    }

    private static void appendValue(StringBuilder out, String label, String value) {
        if (value != null && !value.isBlank()) out.append(label).append(": ").append(value).append('\n');
    }

    private static void appendList(StringBuilder out, String label, List<String> values) {
        if (values != null && !values.isEmpty()) out.append(label).append(": ").append(values).append('\n');
    }

    public ContextCheckpoint copy() {
        ContextCheckpoint copy = new ContextCheckpoint();
        copy.schemaVersion = schemaVersion;
        copy.coveredThroughMessageId = coveredThroughMessageId;
        copy.sourceDigest = sourceDigest;
        copy.estimatedTokens = estimatedTokens;
        copy.createdAt = createdAt;
        copy.goal = goal;
        copy.facts = new ArrayList<>(facts);
        copy.decisions = new ArrayList<>(decisions);
        copy.constraints = new ArrayList<>(constraints);
        copy.completedActions = new ArrayList<>(completedActions);
        copy.openQuestions = new ArrayList<>(openQuestions);
        copy.userPreferences = new ArrayList<>(userPreferences);
        copy.importantToolResults = new ArrayList<>(importantToolResults);
        return copy;
    }

    public int getSchemaVersion() { return schemaVersion; }
    public void setSchemaVersion(int schemaVersion) { this.schemaVersion = schemaVersion; }
    public String getCoveredThroughMessageId() { return coveredThroughMessageId; }
    public void setCoveredThroughMessageId(String coveredThroughMessageId) { this.coveredThroughMessageId = coveredThroughMessageId; }
    public String getSourceDigest() { return sourceDigest; }
    public void setSourceDigest(String sourceDigest) { this.sourceDigest = sourceDigest; }
    public int getEstimatedTokens() { return estimatedTokens; }
    public void setEstimatedTokens(int estimatedTokens) { this.estimatedTokens = estimatedTokens; }
    public long getCreatedAt() { return createdAt; }
    public void setCreatedAt(long createdAt) { this.createdAt = createdAt; }
    public String getGoal() { return goal; }
    public void setGoal(String goal) { this.goal = goal == null ? "" : goal; }
    public List<String> getFacts() { return facts; }
    public void setFacts(List<String> facts) { this.facts = safe(facts); }
    public List<String> getDecisions() { return decisions; }
    public void setDecisions(List<String> decisions) { this.decisions = safe(decisions); }
    public List<String> getConstraints() { return constraints; }
    public void setConstraints(List<String> constraints) { this.constraints = safe(constraints); }
    public List<String> getCompletedActions() { return completedActions; }
    public void setCompletedActions(List<String> completedActions) { this.completedActions = safe(completedActions); }
    public List<String> getOpenQuestions() { return openQuestions; }
    public void setOpenQuestions(List<String> openQuestions) { this.openQuestions = safe(openQuestions); }
    public List<String> getUserPreferences() { return userPreferences; }
    public void setUserPreferences(List<String> userPreferences) { this.userPreferences = safe(userPreferences); }
    public List<String> getImportantToolResults() { return importantToolResults; }
    public void setImportantToolResults(List<String> importantToolResults) { this.importantToolResults = safe(importantToolResults); }

    private static List<String> safe(List<String> values) {
        return values == null ? new ArrayList<>() : new ArrayList<>(values);
    }
}
