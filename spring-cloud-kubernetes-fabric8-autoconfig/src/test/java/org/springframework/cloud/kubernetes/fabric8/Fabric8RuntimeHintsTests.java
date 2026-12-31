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

package org.springframework.cloud.kubernetes.fabric8;

import java.time.Duration;
import java.time.ZonedDateTime;

import io.fabric8.kubernetes.api.model.APIGroup;
import io.fabric8.kubernetes.api.model.APIGroupList;
import io.fabric8.kubernetes.api.model.APIResource;
import io.fabric8.kubernetes.api.model.APIResourceList;
import io.fabric8.kubernetes.api.model.ConfigMap;
import io.fabric8.kubernetes.api.model.ConfigMapList;
import io.fabric8.kubernetes.api.model.EndpointAddress;
import io.fabric8.kubernetes.api.model.EndpointPort;
import io.fabric8.kubernetes.api.model.EndpointSubset;
import io.fabric8.kubernetes.api.model.Endpoints;
import io.fabric8.kubernetes.api.model.EndpointsList;
import io.fabric8.kubernetes.api.model.GroupVersionForDiscovery;
import io.fabric8.kubernetes.api.model.ListOptions;
import io.fabric8.kubernetes.api.model.ObjectMeta;
import io.fabric8.kubernetes.api.model.ObjectReference;
import io.fabric8.kubernetes.api.model.Pod;
import io.fabric8.kubernetes.api.model.PodList;
import io.fabric8.kubernetes.api.model.PodStatus;
import io.fabric8.kubernetes.api.model.Secret;
import io.fabric8.kubernetes.api.model.SecretList;
import io.fabric8.kubernetes.api.model.Service;
import io.fabric8.kubernetes.api.model.ServiceList;
import io.fabric8.kubernetes.api.model.ServicePort;
import io.fabric8.kubernetes.api.model.ServiceSpec;
import io.fabric8.kubernetes.api.model.Status;
import io.fabric8.kubernetes.api.model.WatchEvent;
import io.fabric8.kubernetes.api.model.coordination.v1.Lease;
import io.fabric8.kubernetes.api.model.coordination.v1.LeaseSpec;
import io.fabric8.kubernetes.api.model.discovery.v1.Endpoint;
import io.fabric8.kubernetes.api.model.discovery.v1.EndpointConditions;
import io.fabric8.kubernetes.api.model.discovery.v1.EndpointSlice;
import io.fabric8.kubernetes.api.model.discovery.v1.EndpointSliceList;
import io.fabric8.kubernetes.client.Config;
import io.fabric8.kubernetes.client.KubernetesClientBuilder;
import io.fabric8.kubernetes.client.extended.leaderelection.resourcelock.LeaderElectionRecord;
import io.fabric8.kubernetes.client.http.HttpClient;
import io.fabric8.kubernetes.client.impl.KubernetesClientImpl;
import io.fabric8.kubernetes.client.utils.KubernetesSerialization;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.predicate.RuntimeHintsPredicates;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Tests the runtime hints used by the fabric8 modules.
 *
 * @author wind57
 */
class Fabric8RuntimeHintsTests {

	private final RuntimeHints hints = new RuntimeHints();

	@BeforeEach
	void beforeEach() {
		new Fabric8RuntimeHints().registerHints(hints, getClass().getClassLoader());
	}

	/**
	 * the constructor that KubernetesClientBuilder::build looks up.
	 */
	@Test
	void registersClientConstructor() throws NoSuchMethodException {
		assertThat(
				RuntimeHintsPredicates.reflection()
					.onConstructorInvocation(KubernetesClientImpl.class.getConstructor(HttpClient.class, Config.class,
							KubernetesClientBuilder.ExecutorSupplier.class, KubernetesSerialization.class)))
			.accepts(hints);
	}

	@Test
	void registersListOptions() {
		assertMethod(ListOptions.class, "getLabelSelector");
	}

	@Test
	void registersWatchAndErrorTypes() throws NoSuchMethodException {
		assertHints(WatchEvent.class, "setObject");
		assertHints(Status.class, "setCode");
	}

	@Test
	void registersPods() throws NoSuchMethodException {
		assertHints(PodList.class, "setItems");
		assertHints(Pod.class, "setSpec");
		assertHints(Pod.class, "setStatus");
		assertHints(PodStatus.class, "setConditions");
		assertHints(ObjectMeta.class, "setAnnotations");
	}

	/**
	 * called by Jackson when the API server sends a field that fabric8 does not know
	 * about.
	 */
	@Test
	void registersUnknownFieldSetter() {
		assertMethod(Pod.class, "setAdditionalProperty");
	}

	@Test
	void registersConfigMapsAndSecrets() throws NoSuchMethodException {
		assertHints(ConfigMapList.class, "setItems");
		assertHints(ConfigMap.class, "setData");
		assertHints(SecretList.class, "setItems");
		assertHints(Secret.class, "setData");
		assertHints(ObjectMeta.class, "setLabels");
	}

	@Test
	void registersServices() throws NoSuchMethodException {
		assertHints(ServiceList.class, "setItems");
		assertHints(Service.class, "setSpec");
		assertHints(ServiceSpec.class, "setPorts");
		assertHints(ServicePort.class, "setPort");
	}

	@Test
	void registersEndpoints() throws NoSuchMethodException {
		assertHints(EndpointsList.class, "setItems");
		assertHints(Endpoints.class, "setSubsets");
		assertHints(EndpointSubset.class, "setAddresses");
		assertHints(EndpointAddress.class, "setTargetRef");
		assertHints(EndpointPort.class, "setPort");
		assertHints(ObjectReference.class, "setUid");
	}

	@Test
	void registersEndpointSlices() throws NoSuchMethodException {
		assertHints(EndpointSliceList.class, "setItems");
		assertHints(EndpointSlice.class, "setEndpoints");
		assertHints(Endpoint.class, "setAddresses");
		assertHints(EndpointConditions.class, "setReady");
		assertHints(io.fabric8.kubernetes.api.model.discovery.v1.EndpointPort.class, "setPort");
	}

	@Test
	void registersApiLookups() throws NoSuchMethodException {
		assertHints(APIGroupList.class, "setGroups");
		assertHints(APIGroup.class, "setVersions");
		assertHints(GroupVersionForDiscovery.class, "setGroupVersion");
		assertHints(APIResourceList.class, "setResources");
		assertHints(APIResource.class, "setKind");
	}

	@Test
	void registersLeases() throws NoSuchMethodException {
		assertHints(Lease.class, "setSpec");
		assertHints(LeaseSpec.class, "setHolderIdentity");
	}

	/**
	 * the ConfigMap lock keeps this record as JSON in an annotation. Jackson reads it
	 * through the constructor and writes it through the getters.
	 */
	@Test
	void registersLeaderElectionRecord() throws NoSuchMethodException {
		assertThat(RuntimeHintsPredicates.reflection()
			.onConstructorInvocation(LeaderElectionRecord.class.getConstructor(String.class, Duration.class,
					ZonedDateTime.class, ZonedDateTime.class, int.class)))
			.accepts(hints);
		assertMethod(LeaderElectionRecord.class, "getHolderIdentity");
	}

	private void assertHints(Class<?> type, String setter) throws NoSuchMethodException {
		assertThat(RuntimeHintsPredicates.reflection().onConstructorInvocation(type.getDeclaredConstructor()))
			.accepts(hints);
		assertMethod(type, setter);
	}

	private void assertMethod(Class<?> type, String method) {
		assertThat(RuntimeHintsPredicates.reflection().onMethodInvocation(type, method)).accepts(hints);
	}

}
