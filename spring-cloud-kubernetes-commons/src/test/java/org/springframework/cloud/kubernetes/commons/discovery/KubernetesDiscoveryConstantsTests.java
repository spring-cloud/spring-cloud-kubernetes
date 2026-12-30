/*
 * Copyright 2019-present the original author or authors.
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

package org.springframework.cloud.kubernetes.commons.discovery;

import java.util.Map;

import org.junit.jupiter.api.Test;

import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.PropertySource;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.env.SystemEnvironmentPropertySource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.cloud.kubernetes.commons.discovery.KubernetesDiscoveryConstants.CATALOG_WATCH_PROPERTY_NAME;
import static org.springframework.cloud.kubernetes.commons.discovery.KubernetesDiscoveryConstants.CATALOG_WATCH_PROPERTY_WITH_DEFAULT_VALUE;

/**
 * Tests that the catalog watch delay is picked up in every supported spelling, the way it
 * is resolved by {@code @Scheduled(fixedDelayString = ...)} in the catalog watchers.
 *
 * @author Anuj Malhotra
 */
class KubernetesDiscoveryConstantsTests {

	private static final String PLACEHOLDER = "${" + CATALOG_WATCH_PROPERTY_WITH_DEFAULT_VALUE + "}";

	@Test
	void catalogWatchDelayDefault() {
		StandardEnvironment environment = environment(new MapPropertySource("test", Map.of()));
		assertThat(environment.resolvePlaceholders(PLACEHOLDER)).isEqualTo("30000");
		assertThat(environment.getProperty(CATALOG_WATCH_PROPERTY_NAME)).isNull();
	}

	@Test
	void catalogWatchDelayKebabCase() {
		assertDelay(new MapPropertySource("test",
				Map.of("spring.cloud.kubernetes.discovery.catalog-services-watch-delay", "5000")));
	}

	@Test
	void catalogWatchDelayCamelCase() {
		assertDelay(new MapPropertySource("test",
				Map.of("spring.cloud.kubernetes.discovery.catalogServicesWatchDelay", "5000")));
	}

	@Test
	void catalogWatchDelayEnvironmentVariable() {
		assertDelay(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
				Map.of("SPRING_CLOUD_KUBERNETES_DISCOVERY_CATALOGSERVICESWATCHDELAY", "5000")));
	}

	@Test
	void catalogWatchDelayEnvironmentVariableWithUnderscores() {
		assertDelay(new SystemEnvironmentPropertySource(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME,
				Map.of("SPRING_CLOUD_KUBERNETES_DISCOVERY_CATALOG_SERVICES_WATCH_DELAY", "5000")));
	}

	private static void assertDelay(PropertySource<?> source) {
		StandardEnvironment environment = environment(source);
		assertThat(environment.resolvePlaceholders(PLACEHOLDER)).isEqualTo("5000");
		assertThat(environment.getProperty(CATALOG_WATCH_PROPERTY_NAME)).isEqualTo("5000");
	}

	private static StandardEnvironment environment(PropertySource<?> source) {
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
		environment.getPropertySources().addFirst(source);
		ConfigurationPropertySources.attach(environment);
		return environment;
	}

}
