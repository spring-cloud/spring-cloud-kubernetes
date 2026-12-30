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

package org.springframework.cloud.kubernetes.fabric8.nativeimage;

import java.io.InputStream;
import java.util.List;
import java.util.Map;

import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodStatus;
import io.fabric8.kubernetes.api.model.Service;
import io.fabric8.kubernetes.api.model.apps.Deployment;
import io.fabric8.kubernetes.client.utils.Serialization;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import org.springframework.cloud.kubernetes.integration.tests.commons.Awaitilities;
import org.springframework.cloud.kubernetes.integration.tests.commons.fabric8_client.Fabric8ClientKubernetesFixture;
import org.springframework.cloud.kubernetes.integration.tests.commons.k3s.Fabric8ClientIntegrationTest;
import org.springframework.core.ParameterizedTypeReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.cloud.kubernetes.integration.tests.commons.Commons.builder;
import static org.springframework.cloud.kubernetes.integration.tests.commons.Commons.retrySpec;

/**
 * <pre>
 *     - a single app that uses event based reload, discovery and leader election.
 *     - it is meant to be run against a native image, to prove that our fabric8 hints are enough,
 *       but it does not depend on that: it must pass against a plain JVM image also.
 * </pre>
 *
 * @author wind57
 */
@Fabric8ClientIntegrationTest(withImages = "spring-cloud-kubernetes-fabric8-native-image", rbacNamespaces = "default",
		busyboxNamespaces = "default")
class Fabric8NativeImageIT {

	private static final String NAMESPACE = "default";

	private static final String APP_NAME = "spring-cloud-kubernetes-fabric8-native-image";

	// same as 'spring.cloud.kubernetes.leader.election.lock-name' in application.yaml
	private static final String LOCK_NAME = "fabric8-native-image-lock";

	@BeforeAll
	static void beforeAll(Fabric8ClientKubernetesFixture fixture) {
		fixture.createAndWait(NAMESPACE, configMap(fixture), null);
		fixture.createAndWait(NAMESPACE, deployment(fixture), service(fixture), true);
	}

	@AfterAll
	static void afterAll(Fabric8ClientKubernetesFixture fixture) {
		fixture.deleteAndWait(NAMESPACE, configMap(fixture), null);
		fixture.deleteAndWait(NAMESPACE, deployment(fixture), service(fixture));
		fixture.client().leases().inNamespace(NAMESPACE).withName(LOCK_NAME).delete();
	}

	/**
	 * <pre>
	 *     - the app reads 'app.message' from a config map
	 *     - we change the config map
	 *     - the informer inside the app gets the event and refreshes the context
	 * </pre>
	 */
	@Test
	void eventReload(Fabric8ClientKubernetesFixture fixture) {
		ParameterizedTypeReference<String> type = new ParameterizedTypeReference<>() {
		};
		assertThat(get(fixture, "/message", type)).isEqualTo("initial");

		ConfigMap configMap = configMap(fixture);
		configMap.setData(Map.of("application.properties", "app.message=changed"));
		fixture.client().configMaps().resource(configMap).update();

		Awaitilities.awaitUntil(180, 1000, () -> "changed".equals(get(fixture, "/message", type)));
	}

	/**
	 * <pre>
	 *     - busybox has a service and two pods
	 *     - the app must find that service, and both of its instances
	 * </pre>
	 */
	@Test
	void discovery(Fabric8ClientKubernetesFixture fixture) {
		ParameterizedTypeReference<List<String>> type = new ParameterizedTypeReference<>() {
		};
		assertThat(get(fixture, "/services", type)).contains("busybox-service");

		List<String> busyboxPodIps = fixture.client()
			.pods()
			.inNamespace(NAMESPACE)
			.withLabel("app", "busybox")
			.list()
			.getItems()
			.stream()
			.map(Pod::getStatus)
			.map(PodStatus::getPodIP)
			.toList();

		assertThat(busyboxPodIps).hasSize(2);
		assertThat(get(fixture, "/instances/busybox-service", type)).containsExactlyInAnyOrderElementsOf(busyboxPodIps);
	}

	/**
	 * <pre>
	 *     - there is a single pod, so it must become the leader
	 *     - what the app reports must match the holder of the lease in the cluster
	 * </pre>
	 */
	@Test
	void leaderElection(Fabric8ClientKubernetesFixture fixture) {
		Awaitilities.awaitUntil(180, 1000, () -> Boolean.TRUE.equals(leaderElectionInfo(fixture).get("isLeader")));

		String holder = fixture.client()
			.leases()
			.inNamespace(NAMESPACE)
			.withName(LOCK_NAME)
			.get()
			.getSpec()
			.getHolderIdentity();

		assertThat(leaderElectionInfo(fixture).get("leaderId")).isEqualTo(holder);
	}

	private static Map<String, Object> leaderElectionInfo(Fabric8ClientKubernetesFixture fixture) {
		ParameterizedTypeReference<Map<String, Map<String, Object>>> type = new ParameterizedTypeReference<>() {
		};
		return get(fixture, "/actuator/info", type).get("leaderElection");
	}

	private static <T> T get(Fabric8ClientKubernetesFixture fixture, String path, ParameterizedTypeReference<T> type) {
		int nodePort = fixture.nodePort(NAMESPACE, APP_NAME);
		return builder().baseUrl("http://localhost:" + nodePort + path)
			.build()
			.get()
			.retrieve()
			.bodyToMono(type)
			.retryWhen(retrySpec())
			.block();
	}

	private static ConfigMap configMap(Fabric8ClientKubernetesFixture fixture) {
		InputStream stream = fixture.inputStream("manifests/configmap.yaml");
		return Serialization.unmarshal(stream, ConfigMap.class);
	}

	private static Deployment deployment(Fabric8ClientKubernetesFixture fixture) {
		InputStream stream = fixture.inputStream("manifests/deployment.yaml");
		return Serialization.unmarshal(stream, Deployment.class);
	}

	private static Service service(Fabric8ClientKubernetesFixture fixture) {
		InputStream stream = fixture.inputStream("manifests/service.yaml");
		return Serialization.unmarshal(stream, Service.class);
	}

}
