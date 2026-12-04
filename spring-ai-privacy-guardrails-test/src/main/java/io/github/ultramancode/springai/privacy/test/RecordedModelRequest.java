package io.github.ultramancode.springai.privacy.test;

import java.util.ArrayList;
import java.util.List;

/** Keeps diagnostic field labels alongside the public model request snapshot. */
record RecordedModelRequest(ModelRequestSnapshot snapshot, List<Field> fields) {

    static RecordedModelRequest of(ModelRequestSnapshot.Invocation invocation, List<Field> messages,
            List<ToolDefinitionSnapshot> definitions, List<ToolControlFieldSnapshot> controls) {
        ModelRequestSnapshot snapshot = new ModelRequestSnapshot(invocation,
                messages.stream().map(Field::value).toList(), definitions, controls);
        List<Field> fields = new ArrayList<>(messages);
        for (ToolDefinitionSnapshot definition : definitions) {
            addField(fields, "tool definition name", definition.name());
            addField(fields, "tool description", definition.description());
            addField(fields, "tool input schema", definition.inputSchema());
        }
        for (ToolControlFieldSnapshot control : controls) {
            String source = control.source() == ToolControlFieldSnapshot.Source.ASSISTANT_TOOL_CALL
                    ? "tool call" : "tool response";
            addField(fields, source + " ID", control.id());
            addField(fields, "tool call type", control.toolCallType());
            addField(fields, source + " name", control.name());
        }
        return new RecordedModelRequest(snapshot, List.copyOf(fields));
    }

    static void addField(List<Field> fields, String label, String value) {
        if (value != null) {
            fields.add(new Field(label, value));
        }
    }

    record Field(String label, String value) {
        @Override
        public String toString() {
            return label;
        }
    }
}
