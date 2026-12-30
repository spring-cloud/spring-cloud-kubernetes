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

package org.springframework.cloud.kubernetes.client.discovery;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import io.kubernetes.client.informer.SharedIndexInformer;
import io.kubernetes.client.informer.SharedInformerFactory;
import io.kubernetes.client.informer.cache.Lister;
import io.kubernetes.client.openapi.apis.CoreV1Api;
import io.kubernetes.client.openapi.models.V1EndpointAddress;
import io.kubernetes.client.openapi.models.V1EndpointSubset;
import io.kubernetes.client.openapi.models.V1Endpoints;
import io.kubernetes.client.openapi.models.V1Service;
import jakarta.annotation.PostConstruct;
import jakarta.annotation.PreDestroy;
import org.apache.commons.logging.LogFactory;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.cloud.kubernetes.commons.discovery.KubernetesDiscoveryProperties;
import org.springframework.cloud.kubernetes.commons.discovery.ServiceMetadata;
import org.springframework.cloud.kubernetes.commons.discovery.ServicePortNameAndNumber;
import org.springframework.cloud.kubernetes.commons.discovery.ServicePortSecureResolver;
import org.springframework.core.log.LogAccessor;

import static org.springframework.cloud.kubernetes.client.discovery.KubernetesClientDiscoveryClientUtils.addresses;
import static org.springframework.cloud.kubernetes.client.discovery.KubernetesClientDiscoveryClientUtils.endpointSubsetsPortData;
import static org.springframework.cloud.kubernetes.client.discovery.KubernetesClientDiscoveryClientUtils.postConstruct;
import static org.springframework.cloud.kubernetes.client.discovery.KubernetesClientDiscoveryClientUtils.serviceMetadata;
import static org.springframework.cloud.kubernetes.client.discovery.KubernetesClientInstanceIdHostPodNameSupplier.instanceIdHostPodNameSupplier;
import static org.springframework.cloud.kubernetes.client.discovery.KubernetesClientPodLabelsAndAnnotationsSupplier.podLabelsAndAnnotationsSupplier;
import static org.springframework.cloud.kubernetes.commons.discovery.DiscoveryClientUtils.endpointsPort;
import static org.springframework.cloud.kubernetes.commons.discovery.DiscoveryClientUtils.externalNameServiceInstance;
import static org.springframework.cloud.kubernetes.commons.discovery.DiscoveryClientUtils.serviceInstance;
import static org.springframework.cloud.kubernetes.commons.discovery.DiscoveryClientUtils.serviceInstanceMetadata;
import static org.springframework.cloud.kubernetes.commons.discovery.KubernetesDiscoveryConstants.EXTERNAL_NAME;

abstract class KubernetesClientBlockingAbstractInformerDiscoveryClient implements DiscoveryClient {

	private static final LogAccessor LOG = new LogAccessor(
			LogFactory.getLog(KubernetesClientBlockingAbstractInformerDiscoveryClient.class));

	private final List<SharedInformerFactory> sharedInformerFactories;

	private final List<Lister<V1Service>> serviceListers;

	private final List<Lister<V1Endpoints>> endpointsListers;

	private final Supplier<Boolean> informersReadyFunc;

	private final KubernetesDiscoveryProperties properties;

	private final Predicate<V1Service> predicate;

	private final ServicePortSecureResolver servicePortSecureResolver;

	private final CoreV1Api coreV1Api;

	KubernetesClientBlockingAbstractInformerDiscoveryClient(List<SharedInformerFactory> sharedInformerFactories,
			List<Lister<V1Service>> serviceListers, List<Lister<V1Endpoints>> endpointsListers,
			List<SharedIndexInformer<V1Service>> serviceInformers,
			List<SharedIndexInformer<V1Endpoints>> endpointsInformers, KubernetesDiscoveryProperties properties,
			CoreV1Api coreV1Api, Predicate<V1Service> predicate) {
		this.sharedInformerFactories = sharedInformerFactories;
		this.serviceListers = serviceListers;
		this.endpointsListers = endpointsListers;
		this.coreV1Api = coreV1Api;
		this.properties = properties;
		this.predicate = predicate;

		servicePortSecureResolver = new ServicePortSecureResolver(properties);

		this.informersReadyFunc = () -> {
			boolean serviceInformersReady = serviceInformers.isEmpty() || serviceInformers.stream()
				.map(SharedIndexInformer::hasSynced)
				.reduce(Boolean::logicalAnd)
				.orElse(false);
			boolean endpointsInformersReady = endpointsInformers.isEmpty() || endpointsInformers.stream()
				.map(SharedIndexInformer::hasSynced)
				.reduce(Boolean::logicalAnd)
				.orElse(false);
			return serviceInformersReady && endpointsInformersReady;
		};

	}

	@Override
	public List<String> getServices() {
		List<String> services = serviceListers.stream()
			.flatMap(serviceLister -> serviceLister.list().stream())
			.filter(predicate)
			.map(s -> s.getMetadata().getName())
			.distinct()
			.toList();
		LOG.debug(() -> "will return services : " + services);
		return services;
	}

	@Override
	public List<ServiceInstance> getInstances(String serviceId) {
		Objects.requireNonNull(serviceId, "serviceId must be provided");

		List<V1Service> allServices = serviceListers.stream()
			.flatMap(x -> x.list().stream())
			.filter(service -> service.getMetadata() != null)
			.filter(service -> serviceId.equals(service.getMetadata().getName()))
			.toList();

		List<ServiceInstance> serviceInstances = allServices.stream()
			.filter(predicate)
			.flatMap(service -> serviceInstances(service).stream())
			.collect(Collectors.toCollection(ArrayList::new));

		if (properties.includeExternalNameServices()) {
			LOG.debug(() -> "Searching for 'ExternalName' type of services with serviceId : " + serviceId);
			List<V1Service> externalNameServices = allServices.stream()
				.filter(s -> s.getSpec() != null)
				.filter(s -> EXTERNAL_NAME.equals(s.getSpec().getType()))
				.toList();
			for (V1Service service : externalNameServices) {
				ServiceMetadata serviceMetadata = serviceMetadata(service);
				Map<String, String> serviceInstanceMetadata = serviceInstanceMetadata(Map.of(), serviceMetadata,
						properties);

				KubernetesClientInstanceIdHostPodNameSupplier supplierOne = KubernetesClientInstanceIdHostPodNameSupplier
					.instanceIdHostPodNameSupplier(service);
				ServiceInstance externalNameServiceInstance = externalNameServiceInstance(serviceMetadata, supplierOne,
						serviceInstanceMetadata);
				serviceInstances.add(externalNameServiceInstance);
			}
		}

		return serviceInstances;
	}

	public abstract String description();

	@Override
	public int getOrder() {
		return properties.order();
	}

	@PostConstruct
	void afterPropertiesSet() {
		postConstruct(sharedInformerFactories, properties, informersReadyFunc, serviceListers);
	}

	@PreDestroy
	void preDestroy() {
		sharedInformerFactories.forEach(SharedInformerFactory::stopAllRegisteredInformers);
	}

	private List<ServiceInstance> serviceInstances(V1Service service) {

		String serviceId = service.getMetadata().getName();
		String serviceNamespace = service.getMetadata().getNamespace();

		List<ServiceInstance> instances = new ArrayList<>();

		List<V1Endpoints> allEndpoints = endpointsListers.stream()
			.map(endpointsLister -> endpointsLister.namespace(serviceNamespace).get(serviceId))
			.filter(Objects::nonNull)
			.toList();

		ServiceMetadata k8sServiceMetadata = serviceMetadata(service);

		for (V1Endpoints endpoints : allEndpoints) {
			List<V1EndpointSubset> subsets = endpoints.getSubsets();
			if (subsets == null || subsets.isEmpty()) {
				LOG.debug(() -> "serviceId : " + serviceId + " does not have any subsets");
			}
			else {
				Map<String, Integer> allPortsData = endpointSubsetsPortData(subsets);

				for (V1EndpointSubset endpointSubset : subsets) {

					Map<String, Integer> endpointsPortData = endpointSubsetsPortData(List.of(endpointSubset));
					ServicePortNameAndNumber portData = endpointsPort(endpointsPortData, k8sServiceMetadata,
							properties);

					// if the same port name exists in more than one subset, the metadata
					// must have the port number of the subset this instance belongs to
					Map<String, Integer> portsData = new HashMap<>(allPortsData);
					portsData.putAll(endpointsPortData);
					Map<String, String> serviceInstanceMetadata = serviceInstanceMetadata(portsData, k8sServiceMetadata,
							properties);

					List<V1EndpointAddress> addresses = addresses(endpointSubset, properties);
					for (V1EndpointAddress endpointAddress : addresses) {

						KubernetesClientInstanceIdHostPodNameSupplier instanceIdHostPodNameSupplier = instanceIdHostPodNameSupplier(
								endpointAddress, service);
						KubernetesClientPodLabelsAndAnnotationsSupplier podLabelsAndAnnotationsSupplier = podLabelsAndAnnotationsSupplier(
								coreV1Api, service.getMetadata().getNamespace());

						ServiceInstance serviceInstance = serviceInstance(servicePortSecureResolver, k8sServiceMetadata,
								instanceIdHostPodNameSupplier, podLabelsAndAnnotationsSupplier, portData,
								serviceInstanceMetadata, properties);
						instances.add(serviceInstance);
					}
				}

			}
		}

		return instances;
	}

}
