package io.github.ultramancode.springai.privacy.springai;

import io.github.ultramancode.springai.privacy.boundary.ModelRequestBoundaryConfigurer;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.client.advisor.api.Advisor;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class PrivacyChatClientConfigurerTest {

    @Test
    void registersPrivacyAdvisorsAroundTheSelectedToolOrder() {
        PrivacyChatClientConfigurer privacy = PrivacyChatClientConfigurer.builder(TestPrivacyServices.privacyService())
                .outputProtection(PrivacyOutputAction.TOKENIZE, "blocked")
                .build();

        assertAdvisorOrders(privacy, PrivacyOutputAdvisor.DEFAULT_ORDER, PrivacyToolContextAdvisor.DEFAULT_ORDER,
                PrivacyToolCallValidationAdvisor.DEFAULT_ORDER);
        assertAdvisorOrders(privacy.forToolAdvisorOrder(100), 98, 99, 101);
    }

    private void assertAdvisorOrders(ModelRequestBoundaryConfigurer configurer, int outputOrder,
            int toolContextOrder, int validationOrder) {
        ChatClient.Builder builder = mock(ChatClient.Builder.class);
        configurer.configure(builder);

        ArgumentCaptor<List<Advisor>> advisors = ArgumentCaptor.captor();
        verify(builder).defaultAdvisors(advisors.capture());
        assertThat(advisors.getValue()).extracting(Advisor::getClass, Advisor::getOrder)
                .contains(tuple(PrivacyOutputAdvisor.class, outputOrder),
                        tuple(PrivacyToolContextAdvisor.class, toolContextOrder),
                        tuple(PrivacyToolCallValidationAdvisor.class, validationOrder));
    }
}
