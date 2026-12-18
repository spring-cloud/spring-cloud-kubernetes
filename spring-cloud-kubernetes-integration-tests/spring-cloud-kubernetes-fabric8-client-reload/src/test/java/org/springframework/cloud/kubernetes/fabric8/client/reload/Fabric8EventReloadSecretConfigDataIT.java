/*
 * Copyright 2012-present the original author or authors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.springframework.cloud.kubernetes.fabric8.client.reload;

import java.util.Base64;
import java.util.Map;

import io.fabric8.kubernetes.api.model.ObjectMetaBuilder;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretBuilder;
import io.fabric8.kubernetes.client.KubernetesClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.testcontainers.k3s.K3sContainer;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.cloud.kubernetes.commons.config.Constants;
import org.springframework.cloud.kubernetes.integration.tests.commons.Awaitilities;
import org.springframework.cloud.kubernetes.integration.tests.commons.Phase;
import org.springframework.cloud.kubernetes.integration.tests.commons.fabric8_client.Fabric8ClientKubernetesFixture;
import org.springframework.cloud.kubernetes.integration.tests.commons.k3s.Fabric8ClientIntegrationTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.cloud.kubernetes.fabric8.client.reload.TestAssertions.assertReloadLogStatements;
import static org.springframework.cloud.kubernetes.fabric8.client.reload.TestAssertions.replaceSecret;
import static org.springframework.cloud.kubernetes.fabric8.client.reload.TestAssertions.secret;

/**
 * @author wind57
 */
@TestPropertySource(properties = { "spring.main.cloud-platform=kubernetes",
		"logging.level.org.springframework.cloud.kubernetes.fabric8.config.reload=debug",
		"spring.cloud.kubernetes.client.namespace=default" })
@ActiveProfiles("with-secret")
@Fabric8ClientIntegrationTest(namespaces = { "left", "right" })
class Fabric8EventReloadSecretConfigDataIT extends Fabric8EventReloadBase {

	private static final String LEFT_NAMESPACE = "left";

	private static final String RIGHT_NAMESPACE = "right";

	private static final String SECRET_NAME = "event-reload";

	private static Secret leftSecret;

	private static Secret rightSecret;

	@Autowired
	private KubernetesClient kubernetesClient;

	@Autowired
	private LeftProperties leftProperties;

	@Autowired
	private RightProperties rightProperties;

	@BeforeAll
	static void beforeAllLocal(Fabric8ClientKubernetesFixture fabric8KubernetesFixture, K3sContainer container) {
		configureConfigDataKubernetesClient(container);

		leftSecret = configDataSecret(LEFT_NAMESPACE, "left.value=left-initial", Map.of());
		rightSecret = configDataSecret(RIGHT_NAMESPACE, "right.value=right-initial", Map.of());
		secret(Phase.CREATE, fabric8KubernetesFixture, leftSecret, LEFT_NAMESPACE);
		secret(Phase.CREATE, fabric8KubernetesFixture, rightSecret, RIGHT_NAMESPACE);
	}

	@AfterAll
	static void afterAllLocal(Fabric8ClientKubernetesFixture fabric8KubernetesFixture) {
		secret(Phase.DELETE, fabric8KubernetesFixture, leftSecret, LEFT_NAMESPACE);
		secret(Phase.DELETE, fabric8KubernetesFixture, rightSecret, RIGHT_NAMESPACE);
	}

	/**
	 * <pre>
	 *     - secrets with the same name exist in namespaces left and right, and both are loaded through Config Data
	 *     - the event detector watches only namespace right
	 *     - changing metadata on the right Secret without changing its data does not trigger a refresh
	 *     - changing the right Secret's data triggers a refresh, while the left value remains unchanged
	 * </pre>
	 */
	@Test
	void test(CapturedOutput output) {
		assertReloadLogStatements("added secret informer for namespace", "added configmap informer for namespace",
				output);
		assertThat(leftProperties.getValue()).isEqualTo("left-initial");
		assertThat(rightProperties.getValue()).isEqualTo("right-initial");

		Secret rightSecretWithSameData = configDataSecret(RIGHT_NAMESPACE, "right.value=right-initial",
				Map.of("letter", "a"));
		replaceSecret(kubernetesClient, rightSecretWithSameData, RIGHT_NAMESPACE);

		Awaitilities.awaitUntil(60, 1000,
				() -> output.getOut().contains("Secret event-reload was updated in namespace right"));
		Awaitilities.awaitUntil(60, 1000,
				() -> output.getOut().contains("data in Secret has not changed, will not reload"));

		assertThat(leftProperties.getValue()).isEqualTo("left-initial");
		assertThat(rightProperties.getValue()).isEqualTo("right-initial");

		Secret rightSecretAfterChange = configDataSecret(RIGHT_NAMESPACE, "right.value=right-after-change",
				Map.of("letter", "a"));
		replaceSecret(kubernetesClient, rightSecretAfterChange, RIGHT_NAMESPACE);

		Awaitilities.awaitUntil(60, 1000, () -> rightProperties.getValue().equals("right-after-change"));
		assertThat(leftProperties.getValue()).isEqualTo("left-initial");
	}

	private static Secret configDataSecret(String namespace, String properties, Map<String, String> labels) {
		return new SecretBuilder()
			.withMetadata(
					new ObjectMetaBuilder().withName(SECRET_NAME).withNamespace(namespace).withLabels(labels).build())
			.withData(
					Map.of(Constants.APPLICATION_PROPERTIES, Base64.getEncoder().encodeToString(properties.getBytes())))
			.build();
	}

}
