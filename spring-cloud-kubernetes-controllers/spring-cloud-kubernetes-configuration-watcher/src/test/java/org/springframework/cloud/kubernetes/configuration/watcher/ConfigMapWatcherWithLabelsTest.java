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

package org.springframework.cloud.kubernetes.configuration.watcher;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.client.WireMock;
import io.kubernetes.client.openapi.ApiClient;
import io.kubernetes.client.openapi.JSON;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.models.V1ConfigMap;
import io.kubernetes.client.openapi.models.V1ConfigMapList;
import io.kubernetes.client.openapi.models.V1ListMeta;
import io.kubernetes.client.openapi.models.V1ObjectMeta;
import io.kubernetes.client.util.ClientBuilder;
import io.kubernetes.client.util.Watch;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;
import org.mockito.Mockito;
import reactor.core.publisher.Mono;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.cloud.kubernetes.client.KubernetesClientUtils;
import org.springframework.cloud.kubernetes.commons.KubernetesNamespaceProvider;
import org.springframework.cloud.kubernetes.integration.tests.commons.Awaitilities;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.stubFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static io.kubernetes.client.informer.EventType.MODIFIED;

/**
 * @author wind57
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
		classes = ConfigMapWatcherWithLabelsTest.TestConfig.class,
		properties = { "spring.main.cloud-platform=KUBERNETES", "spring.config.import=",
				"spring.cloud.kubernetes.reload.enabled=false", "spring.cloud.kubernetes.discovery.enabled=false",
				"spring.cloud.kubernetes.reload.mode=EVENT",
				"spring.cloud.kubernetes.reload.monitoring-config-maps=true",
				"spring.cloud.kubernetes.reload.monitoring-secrets=false",
				"spring.cloud.kubernetes.reload.config-maps-labels[spring.cloud.kubernetes.config]=true",
				"spring.cloud.kubernetes.leader.election.enabled=false",
				"spring.cloud.kubernetes.configuration.watcher.refresh-delay=1ms" })
class ConfigMapWatcherWithLabelsTest {

	private static final String PATH = "^/api/v1/namespaces/default/configmaps.*";

	private static final MockedStatic<KubernetesClientUtils> KUBERNETES_CLIENT_UTILS_MOCKED_STATIC = Mockito
		.mockStatic(KubernetesClientUtils.class);

	private static WireMockServer wireMockServer;

	private static final List<Set<String>> OBSERVED_SERVICE_NAMES = new CopyOnWriteArrayList<>();

	@BeforeAll
	static void beforeAll() {
		wireMockServer = new WireMockServer(options().dynamicPort());
		wireMockServer.start();
		WireMock.configureFor("localhost", wireMockServer.port());

		ApiClient apiClient = new ClientBuilder().setBasePath("http://localhost:" + wireMockServer.port()).build();

		KUBERNETES_CLIENT_UTILS_MOCKED_STATIC.when(() -> KubernetesClientUtils.getApplicationNamespace(Mockito.eq(null),
				Mockito.anyString(), Mockito.any(KubernetesNamespaceProvider.class)))
			.thenReturn("default");

		KUBERNETES_CLIENT_UTILS_MOCKED_STATIC.when(KubernetesClientUtils::kubernetesApiClient).thenReturn(apiClient);

		KUBERNETES_CLIENT_UTILS_MOCKED_STATIC.when(KubernetesClientUtils::createApiClientForInformerClient)
			.thenReturn(apiClient);

		stubWatcher();

	}

	@AfterAll
	static void afterAll() {
		wireMockServer.stop();
		KUBERNETES_CLIENT_UTILS_MOCKED_STATIC.close();
	}

	@AfterEach
	void afterEach() {
		WireMock.reset();
	}

	/**
	 * <pre>
	 *   	There are two shared informers that are created in the configuration watcher
	 *     		- HttpBasedConfigMapWatchChangeDetector that has onEvent that delegates to
	 *       	  WatcherUtil::onEvent
	 *     		- KubernetesClientEventBasedConfigMapChangeDetector
	 *
	 *      The first one is needed to be able to restart apps via the actuator, for example.
	 *      The second one is needed to reload properties of the configuration watcher itself.
	 *      In this test, we only care about the HttpBasedConfigMapWatchChangeDetector, as such we will set:
	 *
	 *          spring.cloud.kubernetes.reload.enabled=false
	 *
	 *      We set-up the informer to catch two calls:
	 *      	- the initial ConfigMap targets app-one
	 *      	- the modified ConfigMap targets app-two
	 * </pre>
	 */
	@Test
	void test() {
		Awaitilities.awaitUntil(10, 1000, () -> OBSERVED_SERVICE_NAMES.size() == 2);
		Assertions.assertThat(OBSERVED_SERVICE_NAMES).containsExactly(Set.of("app-one"), Set.of("app-two"));
	}

	private static void stubWatcher() {
		// ------------------------------------------------------------------------------------------------------------
		// 0. initial request of the informer ( resourceVersion=0 )
		// initial refresh target is app-one
		V1ConfigMap myConfigMapInitial = new V1ConfigMap()
			.metadata(new V1ObjectMeta().namespace("default")
				.annotations(Map.of(ConfigMapKubernetesSource.CONFIGMAP_SERVICE_NAMES_ANNOTATION, "app-one"))
				.labels(Map.of("spring.cloud.kubernetes.config", "true"))
				.name("my-configmap"))
			.data(Map.of("color", "white"));
		V1ConfigMapList myConfigMapListInitial = new V1ConfigMapList().metadata(new V1ListMeta().resourceVersion("1"))
			.items(List.of(myConfigMapInitial));

		stubFor(get(urlMatching(PATH)).withQueryParam("watch", equalTo("false"))
			.withQueryParam("resourceVersion", equalTo("0"))
			.withQueryParam("labelSelector", equalTo("spring.cloud.kubernetes.config=true"))
			.willReturn(aResponse().withStatus(200).withBody(JSON.serialize(myConfigMapListInitial))));

		// ------------------------------------------------------------------------------------------------------------
		// 1. first watch response to request with resourceVersion=1
		// refresh target changed to app-two
		V1ConfigMap myConfigMapChanged = new V1ConfigMap()
			.metadata(new V1ObjectMeta().namespace("default")
				.annotations(Map.of(ConfigMapKubernetesSource.CONFIGMAP_SERVICE_NAMES_ANNOTATION, "app-two"))
				.labels(Map.of("spring.cloud.kubernetes.config", "true"))
				.name("my-configmap")
				.resourceVersion("2"))
			.data(Map.of("color", "blue"));

		Watch.Response<V1ConfigMap> watchResponseOne = new Watch.Response<>(MODIFIED.name(), myConfigMapChanged);

		stubFor(get(urlMatching(PATH)).withQueryParam("watch", equalTo("true"))
			.withQueryParam("resourceVersion", equalTo("1"))
			.withQueryParam("labelSelector", equalTo("spring.cloud.kubernetes.config=true"))
			.willReturn(aResponse().withStatus(200).withBody(JSON.serialize(watchResponseOne))));

		// ------------------------------------------------------------------------------------------------------------
		// 2. all future calls to informer ( any call with resourceVersion >= 2 )
		stubFor(get(urlMatching(PATH)).withQueryParam("watch", equalTo("true"))
			.withQueryParam("resourceVersion", WireMock.matching("[2-9][0-9]*"))
			.withQueryParam("labelSelector", equalTo("spring.cloud.kubernetes.config=true"))
			.willReturn(aResponse().withStatus(200).withBody("")));
	}

	@TestConfiguration
	static class TestConfig {

		@Bean
		@Primary
		CoreV1Api coreV1Api() {
			return new CoreV1Api(new ClientBuilder().setBasePath(wireMockServer.baseUrl()).build());
		}

		@Bean
		KubernetesNamespaceProvider kubernetesNamespaceProvider() {
			KubernetesNamespaceProvider namespaceProvider = Mockito.mock(KubernetesNamespaceProvider.class);
			Mockito.when(namespaceProvider.getNamespace()).thenReturn("default");
			return namespaceProvider;
		}

		@Bean
		HttpRefreshTrigger httpRefreshTrigger() {
			HttpRefreshTrigger refreshTrigger = Mockito.mock(HttpRefreshTrigger.class);
			Mockito.when(refreshTrigger.triggerRefresh(Mockito.any())).thenAnswer(invocation -> {
				KubernetesSource kubernetesSource = invocation.getArgument(0);
				return Mono.fromRunnable(() -> OBSERVED_SERVICE_NAMES.add(kubernetesSource.serviceNames()));
			});

			return refreshTrigger;
		}

	}

}
