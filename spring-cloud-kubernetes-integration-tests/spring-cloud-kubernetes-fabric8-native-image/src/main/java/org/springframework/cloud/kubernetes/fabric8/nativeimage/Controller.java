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

import java.util.List;

import org.springframework.cloud.client.ServiceInstance;
import org.springframework.cloud.client.discovery.DiscoveryClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * @author wind57
 */
@RestController
class Controller {

	private final AppProperties appProperties;

	private final DiscoveryClient discoveryClient;

	Controller(AppProperties appProperties, DiscoveryClient discoveryClient) {
		this.appProperties = appProperties;
		this.discoveryClient = discoveryClient;
	}

	@GetMapping("/message")
	String message() {
		return appProperties.getMessage();
	}

	@GetMapping("/services")
	List<String> services() {
		return discoveryClient.getServices();
	}

	@GetMapping("/instances/{serviceId}")
	List<String> instances(@PathVariable("serviceId") String serviceId) {
		return discoveryClient.getInstances(serviceId).stream().map(ServiceInstance::getHost).toList();
	}

}
