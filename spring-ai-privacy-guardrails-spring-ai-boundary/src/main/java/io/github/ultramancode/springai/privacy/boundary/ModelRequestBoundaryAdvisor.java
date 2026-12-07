package io.github.ultramancode.springai.privacy.boundary;

import io.micrometer.observation.Observation;
import io.micrometer.observation.contextpropagation.ObservationThreadLocalAccessor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClientRequest;
import org.springframework.ai.chat.client.ChatClientResponse;
import org.springframework.ai.chat.client.advisor.ChatModelCallAdvisor;
import org.springframework.ai.chat.client.advisor.ChatModelStreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.Advisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisor;
import org.springframework.ai.chat.client.advisor.api.CallAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisor;
import org.springframework.ai.chat.client.advisor.api.StreamAdvisorChain;
import org.springframework.ai.chat.client.advisor.api.ToolAdvisor;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;

/** Executes the selected client's fixed phase plan before every model call, including tool loops. */
final class ModelRequestBoundaryAdvisor implements CallAdvisor, StreamAdvisor {
    static final int DEFAULT_ORDER = ModelRequestBoundarySpec.DEFAULT_ORDER;
    private static final Logger logger = LoggerFactory.getLogger(ModelRequestBoundaryAdvisor.class);
    private final ModelRequestBoundaryPlan plan;

    ModelRequestBoundaryAdvisor(ModelRequestBoundaryPlan plan) {
        this.plan = Objects.requireNonNull(plan, "plan");
    }

    boolean containsStage(Object stage) {
        return plan.containsStage(stage);
    }

    boolean containsStageType(Class<?> type) {
        return plan.containsStageType(type);
    }

    @Override
    public ChatClientResponse adviseCall(ChatClientRequest request, CallAdvisorChain chain) {
        validateAdvisorChain(chain.getCallAdvisors(), true);
        ChatClientRequest prepared = plan.prepare(request, false);
        checkInterrupted();
        return chain.nextCall(prepared);
    }

    @Override
    public Flux<ChatClientResponse> adviseStream(ChatClientRequest request, StreamAdvisorChain chain) {
        // A streamed request is prepared on the subscribing thread or a worker thread, where this advisor's
        // observation is not current. Restore it so that events and observations created during preparation
        // are recorded under it.
        return Flux.deferContextual(contextView -> {
            Observation advisorObservation =
                    contextView.getOrDefault(ObservationThreadLocalAccessor.KEY, Observation.NOOP);
            if (!plan.hasInspection()) {
                return chain.nextStream(prepareStream(request, chain, advisorObservation));
            }
            // Schedule request preparation per subscription for blocking inspection.
            // Cancellation requests interruption. Inspectors must cooperate to stop promptly.
            return Mono.fromCallable(() -> prepareStream(request, chain, advisorObservation))
                    .subscribeOn(Schedulers.boundedElastic())
                    .flatMapMany(prepared -> {
                        checkInterrupted();
                        return chain.nextStream(prepared);
                    });
        });
    }

    private ChatClientRequest prepareStream(ChatClientRequest request, StreamAdvisorChain chain,
            Observation advisorObservation) {
        try (Observation.Scope ignored = advisorObservation.openScope()) {
            validateAdvisorChain(chain.getStreamAdvisors(), true);
            return plan.prepare(request, true);
        }
    }

    void validateAdvisorChain(List<? extends Advisor> advisors, boolean warnAboutAdvisorsAfterBoundary) {
        int boundaryIndex = advisors.indexOf(this);
        long boundaryCount = advisors.stream().filter(ModelRequestBoundaryAdvisor.class::isInstance).count();
        if (boundaryIndex < 0 || boundaryCount != 1) {
            throw new IllegalStateException("Exactly one managed model request boundary is required");
        }
        long modelAdvisorCount = advisors.stream().filter(ModelRequestBoundaryAdvisor::isModelAdvisor).count();
        Advisor lastAdvisor = advisors.get(advisors.size() - 1);
        if (plan.hasInspection()
                && (modelAdvisorCount != 1 || !isModelAdvisor(lastAdvisor))) {
            throw new IllegalStateException(
                    "The advisor chain must contain exactly one model advisor, and that advisor must be last.");
        }
        validateAdvisorsAfterBoundary(advisors, boundaryIndex, warnAboutAdvisorsAfterBoundary);
    }

    private void validateAdvisorsAfterBoundary(List<? extends Advisor> advisors, int boundaryIndex,
            boolean warnAboutAdvisorsAfterBoundary) {
        List<String> downstreamAdvisorDescriptions = new ArrayList<>();
        for (int i = boundaryIndex + 1; i < advisors.size(); i++) {
            Advisor advisor = advisors.get(i);
            if (advisor instanceof ToolAdvisor) {
                throw new IllegalStateException("Tool advisors must run before the model request boundary");
            }
            if (!isModelAdvisor(advisor)) {
                downstreamAdvisorDescriptions.add(advisor.getName() + "(order=" + advisor.getOrder() + ")");
            }
        }
        if (plan.hasInspection() && !downstreamAdvisorDescriptions.isEmpty()) {
            if (!plan.allowsAdvisorsAfterBoundary()) {
                throw new IllegalStateException("Advisors after inspection require explicit opt-in: " + downstreamAdvisorDescriptions);
            }
            if (warnAboutAdvisorsAfterBoundary) {
                logger.warn("Advisors after the model request boundary were explicitly allowed: {}. "
                        + "Their changes to model input are not inspected again before the model call.", downstreamAdvisorDescriptions);
            }
        }
    }

    private static boolean isModelAdvisor(Advisor advisor) {
        return advisor.getClass() == ChatModelCallAdvisor.class || advisor.getClass() == ChatModelStreamAdvisor.class;
    }

    private static void checkInterrupted() {
        if (Thread.currentThread().isInterrupted()) {
            throw new CancellationException("Model request boundary interrupted");
        }
    }

    @Override
    public String getName() {
        return "ModelRequestBoundaryAdvisor";
    }

    @Override
    public int getOrder() {
        return DEFAULT_ORDER;
    }
}
