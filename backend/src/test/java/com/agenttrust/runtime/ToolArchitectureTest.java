package com.agenttrust.runtime;

import static org.assertj.core.api.Assertions.*;

import java.lang.classfile.*;
import java.lang.classfile.constantpool.*;
import java.lang.classfile.instruction.InvokeInstruction;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.Test;

class ToolArchitectureTest {
    // Read actual JVM references, including compiler-generated lambdas and bridge methods.
    @Test
    void onlyOrchestratorDispatchesAndMocksHaveNoAmbientServices() throws Exception {
        var root = Path.of("target/classes/com/agenttrust");
        var tools = new HashSet<String>();
        var preparers = new HashSet<String>();
        var dispatchers = new HashSet<String>();
        var classes = new ArrayList<ClassModel>();
        try (var files = Files.walk(root)) {
            for (var file : files.filter(p -> p.toString().endsWith(".class")).toList()) {
                var model = ClassFile.of().parse(file);
                classes.add(model);
                if (model.interfaces().stream()
                        .anyMatch(i -> i.asInternalName().equals("com/agenttrust/runtime/QueryTool")))
                    tools.add(model.thisClass().asInternalName());
            }
        }
        String remote = "com/agenttrust/procurement/RemoteCatalog";
        assertThat(tools)
                .containsExactlyInAnyOrder(
                        "com/agenttrust/procurement/demo/MockCatalog",
                        "com/agenttrust/scheduling/MockCalendar",
                        remote);
        for (var model : classes) {
            String self = model.thisClass().asInternalName();
            boolean mock = !self.startsWith(remote)
                    && tools.stream().anyMatch(tool -> self.equals(tool) || self.startsWith(tool + "$"));
            for (var entry : model.constantPool()) {
                if (entry instanceof ClassEntry ref) {
                    String dependency = ref.asInternalName();
                    if (self.startsWith(remote))
                        assertThat(dependency)
                                .matches(
                                        "\\[B|java/(lang|util)/.*|com/agenttrust/(runtime/QueryTool.*|evidence/AgentTraceContext|remote/AgentTransport|procurement/(RemoteCatalog|ProcurementAgents([$](Query|Quote))?))");
                    if (mock)
                        assertThat(dependency)
                                .as(self)
                                .matches(
                                        "java/(lang|util)/.*|com/agenttrust/(runtime/QueryTool.*|evidence/AgentTraceContext|procurement/(demo/(MockCatalog([$]1)?|Scenario)|ProcurementAgents([$](Query|Quote))?)|scheduling/(MockCalendar([$]1)?|SchedulingService([$]Scenario)?|SchedulingAgents([$](Lookup|Availability))?))");
                    if (self.startsWith("com/agenttrust/runtime/"))
                        assertThat(dependency)
                                .doesNotStartWith("com/agenttrust/procurement/")
                                .doesNotStartWith("com/agenttrust/scheduling/");
                }
            }
            for (var method : model.methods()) {
                if (method.code().isEmpty()) continue;
                for (var instruction : method.code().get()) {
                    if (!(instruction instanceof InvokeInstruction call)) continue;
                    String owner = call.owner().asInternalName();
                    if (mock)
                        assertThat(owner)
                                .isNotIn(
                                        "com/agenttrust/scheduling/SchedulingService",
                                        "com/agenttrust/scheduling/SchedulingAgents",
                                        "com/agenttrust/procurement/ProcurementAgents");
                    if (call.name().equalsString("invoke")
                            && (tools.contains(owner) || owner.equals("com/agenttrust/runtime/QueryTool")))
                        assertThat(self).isIn("com/agenttrust/runtime/TracedInvocations", owner);
                    if (!self.equals(owner) && owner.equals("com/agenttrust/runtime/TracedInvocations")) {
                        assertThat(call.name().stringValue()).isIn("prepare", "invokeBatch");
                        if (call.name().equalsString("prepare")) preparers.add(self);
                        else dispatchers.add(self);
                    }
                }
            }
        }
        assertThat(preparers)
                .containsExactlyInAnyOrder(
                        "com/agenttrust/procurement/SearchRound", "com/agenttrust/scheduling/MeetingRound");
        assertThat(dispatchers)
                .containsExactlyInAnyOrder(
                        "com/agenttrust/procurement/SearchTransport", "com/agenttrust/scheduling/MeetingRound");
    }
}
