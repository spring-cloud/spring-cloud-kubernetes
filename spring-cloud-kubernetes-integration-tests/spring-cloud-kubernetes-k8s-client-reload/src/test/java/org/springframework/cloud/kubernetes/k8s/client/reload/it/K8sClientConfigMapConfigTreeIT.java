/*
 * Copyright 2013-present the original author or authors.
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

package org.springframework.cloud.kubernetes.k8s.client.reload.it;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import io.kubernetes.client.openapi.ApiException;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.models.V1ConfigMap;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.springframework.cloud.kubernetes.integration.tests.commons.Awaitilities;
import org.springframework.cloud.kubernetes.integration.tests.commons.Phase;
import org.springframework.cloud.kubernetes.integration.tests.commons.k3s.NativeClientIntegrationTest;
import org.springframework.cloud.kubernetes.integration.tests.commons.native_client.NativeClientKubernetesFixture;
import org.springframework.http.HttpMethod;
import org.springframework.web.reactive.function.client.WebClient;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.cloud.kubernetes.integration.tests.commons.Commons.builder;
import static org.springframework.cloud.kubernetes.integration.tests.commons.Commons.retrySpec;

/**
 * Run this test against an AOT native image with:
 *
 * <pre>
 * mvn -pl spring-cloud-kubernetes-integration-tests/spring-cloud-kubernetes-k8s-client-reload \
 *   -Pnative \
 *   -Dspring-boot.build-image.cleanCache=true \
 *   '-Dspring-boot.aot.jvmArguments=-Dspring.profiles.active=mount' \
 *   -am verify \
 *   -DtestsToRun='org/springframework/cloud/kubernetes/k8s/client/reload/it/K8sClientConfigMapConfigTreeIT.java'
 * </pre>
 *
 * @author wind57
 */
@NativeClientIntegrationTest(
		withImages = { "spring-cloud-kubernetes-k8s-client-reload", "spring-cloud-kubernetes-configuration-watcher" },
		rbacNamespaces = "default",
		configurationWatcher = @NativeClientIntegrationTest.ConfigurationWatcher(enabled = true,
				watchNamespaces = "default"))
class K8sClientConfigMapConfigTreeIT extends K8sClientReloadBase {

	@BeforeAll
	static void beforeAllLocal(NativeClientKubernetesFixture fixture) {
		manifests(Phase.CREATE, fixture, "default");
	}

	@AfterAll
	static void afterAll(NativeClientKubernetesFixture fixture) {
		manifests(Phase.DELETE, fixture, "default");
	}

	/**
	 * <pre>
	 *     - we have "spring.config.import: kubernetes:,configtree:/tmp/", which means we will 'locate' property sources
	 *       from config maps.
	 *     - the property above means that at the moment we will be searching for config maps that only
	 *       match the application name, in this specific test there is no such config map.
	 *     - what we will also read, is /tmp directory according to configtree rules.
	 *       As such, a property "props.key" will be in environment.
	 *
	 *     - we then change the config map content, wait for configuration watcher to pick up the change
	 *       and schedule a refresh event, based on http.
	 * </pre>
	 */
	@Test
	void test(NativeClientKubernetesFixture fixture) throws ApiException {
		String namespace = "default";
		String serviceName = "spring-cloud-kubernetes-k8s-client-reload";
		int nodePort = fixture.nodePort(namespace, serviceName);
		WebClient webClient = builder().baseUrl("http://localhost:" + nodePort + "/configmap").build();
		String result = webClient.method(HttpMethod.GET)
			.retrieve()
			.bodyToMono(String.class)
			.retryWhen(retrySpec())
			.block();

		// we first read the initial value from the configmap
		assertThat(result).isEqualTo("as-mount-initial");

		// replace data in configmap and wait for configuration watcher to pick it up.
		V1ConfigMap configMapConfigTree = fixture.yaml("mount/configmap.yaml", V1ConfigMap.class);
		configMapConfigTree.setData(Map.of("from.properties.configmap.key", "as-mount-changed"));
		// add label so that configuration-watcher picks this up
		Map<String, String> existingLabels = new HashMap<>(
				Optional.ofNullable(configMapConfigTree.getMetadata().getLabels()).orElse(new HashMap<>()));
		existingLabels.put("spring.cloud.kubernetes.config", "true");
		configMapConfigTree.getMetadata().setLabels(existingLabels);

		// add app annotation
		Map<String, String> existingAnnotations = new HashMap<>(
				Optional.ofNullable(configMapConfigTree.getMetadata().getAnnotations()).orElse(new HashMap<>()));
		existingAnnotations.put("spring.cloud.kubernetes.configmap.apps", "spring-cloud-kubernetes-k8s-client-reload");
		configMapConfigTree.getMetadata().setAnnotations(existingAnnotations);

		new CoreV1Api()
			.replaceNamespacedConfigMap(configMapConfigTree.getMetadata().getName(),
					configMapConfigTree.getMetadata().getNamespace(), configMapConfigTree)
			.execute();

		Awaitilities.awaitUntil(180, 1000,
				() -> webClient.method(HttpMethod.GET)
					.retrieve()
					.bodyToMono(String.class)
					.retryWhen(retrySpec())
					.block()
					.equals("as-mount-changed"));
	}

}
