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

package org.springframework.cloud.kubernetes.commons.config;

import java.util.Map;

import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;

import org.springframework.mock.env.MockEnvironment;

/**
 * @author wind57
 */
class SourceDataEntriesProcessorTests {

	@Test
	void testSingleYml() {

		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(Map.of("one.yml", "key: \n value"),
				new MockEnvironment());

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("key", "value"));
	}

	@Test
	void testSingleYaml() {

		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(Map.of("one.yaml", "key: \n value"),
				new MockEnvironment());

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("key", "value"));
	}

	@Test
	void testSingleProperties() {

		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(Map.of("one.properties", "key=value"),
				new MockEnvironment());

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("key", "value"));
	}

	@Test
	void testSinglePropertiesNonAsciiCharacters() {

		Map<String, Object> result = SourceDataEntriesProcessor
			.processAllEntries(Map.of("one.properties", "key=Caf\u00e9 \u6771\u4eac"), new MockEnvironment());

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("key", "Caf\u00e9 \u6771\u4eac"));
	}

	/**
	 * <pre>
	 *	- two properties present, one is a properties file.
	 *	- characters outside ASCII are kept, both literal and unicode escaped ones.
	 * </pre>
	 */
	@Test
	void twoEntriesPropertiesFileWithNonAsciiCharacters() {

		Map.Entry<String, String> one = Map.entry("one", "1");
		Map.Entry<String, String> application = Map.entry("application.properties",
				"literal=Caf\u00e9 \u6771\u4eac\nescaped=Caf\\u00e9");
		Map<String, String> map = Map.ofEntries(one, application);

		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, new MockEnvironment());

		Assertions.assertThat(result)
			.containsExactlyInAnyOrderEntriesOf(
					Map.of("one", "1", "literal", "Caf\u00e9 \u6771\u4eac", "escaped", "Caf\u00e9"));
	}

	/**
	 * <pre>
	 *	two properties present, none are file treated
	 * </pre>
	 */
	@Test
	void twoEntriesNoneFileTreated() {

		Map.Entry<String, String> one = Map.entry("one", "1");
		Map.Entry<String, String> two = Map.entry("two", "2");
		Map<String, String> map = Map.ofEntries(one, two);

		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, new MockEnvironment());

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("one", "1", "two", "2"));
	}

	/**
	 * <pre>
	 *	- two properties present, none are file treated.
	 *  - even if there is a application.yaml, it is not taken since it is != spring.application.name
	 * </pre>
	 */
	@Test
	void twoEntriesOneIsYamlButNotTaken() {

		Map.Entry<String, String> one = Map.entry("one", "1");
		Map.Entry<String, String> myName = Map.entry("my-name.yaml", "color: \n blue");
		Map<String, String> map = Map.ofEntries(one, myName);

		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, new MockEnvironment());

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("one", "1"));
	}

	/**
	 * <pre>
	 *	- two properties present, both taken.
	 *  - second one is treated as a file, since it's name matches "spring.application.name"
	 * </pre>
	 */
	@Test
	void twoEntriesBothTaken() {

		Map.Entry<String, String> one = Map.entry("one", "1");
		Map.Entry<String, String> application = Map.entry(Constants.APPLICATION_YAML, "color: \n blue");
		Map<String, String> map = Map.ofEntries(one, application);

		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, new MockEnvironment());

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("one", "1", "color", "blue"));
	}

	/**
	 * <pre>
	 *	- three properties present, all taken.
	 *  - second one is treated as a file, since it's name matches "spring.application.name"
	 *  - third one is taken since it matches one active profile
	 * </pre>
	 */
	@Test
	void threeEntriesAllTaken() {

		Map.Entry<String, String> one = Map.entry("one", "1");
		Map.Entry<String, String> application = Map.entry(Constants.APPLICATION_PROPERTIES, "color=blue");
		Map.Entry<String, String> applicationDev = Map.entry("application-dev.properties", "fit=sport");
		Map<String, String> map = Map.ofEntries(one, application, applicationDev);

		MockEnvironment env = new MockEnvironment();
		env.setActiveProfiles("dev");
		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, env);

		Assertions.assertThat(result)
			.containsExactlyInAnyOrderEntriesOf(Map.of("one", "1", "color", "blue", "fit", "sport"));
	}

	/**
	 * <pre>
	 *	- five properties present, four are taken
	 *  - second one is treated as a file, since it's name matches "spring.application.name"
	 *  - third one is taken since it matches one active profile
	 *  - fourth one is taken since it matches one active profile
	 * </pre>
	 */
	@Test
	void fiveEntriesFourTaken() {

		Map.Entry<String, String> one = Map.entry("one", "1");
		Map.Entry<String, String> jacket = Map.entry("jacket.properties", "name=jacket");
		Map.Entry<String, String> jacketFit = Map.entry("jacket-fit.properties", "fit=sport");
		Map.Entry<String, String> jacketColor = Map.entry("jacket-color.properties", "color=black");
		Map.Entry<String, String> jacketSeason = Map.entry("jacket-season.properties", "season=summer");
		Map<String, String> map = Map.ofEntries(one, jacket, jacketFit, jacketColor, jacketSeason);

		MockEnvironment env = new MockEnvironment();
		env.setProperty("spring.application.name", "jacket");
		env.setActiveProfiles("fit", "color");
		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, env);

		Assertions.assertThat(result)
			.containsExactlyInAnyOrderEntriesOf(Map.of("one", "1", "name", "jacket", "color", "black", "fit", "sport"));
	}

	/**
	 * <pre>
	 *	- "spring.application.name" has a dot in it
	 *	- only the file that matches the entire name is taken
	 * </pre>
	 */
	@Test
	void applicationNameWithDot() {

		Map.Entry<String, String> orders = Map.entry("orders.api.properties", "timeout=30");
		Map.Entry<String, String> payments = Map.entry("payments.properties", "timeout=99");
		Map<String, String> map = Map.ofEntries(orders, payments);

		MockEnvironment env = new MockEnvironment();
		env.setProperty("spring.application.name", "orders.api");
		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, env);

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("timeout", "30"));
	}

	/**
	 * <pre>
	 *	- active profile has a dot in it
	 *	- both the application file and the profile file are taken
	 * </pre>
	 */
	@Test
	void profileNameWithDot() {

		Map.Entry<String, String> orders = Map.entry("orders.yaml", "color: blue");
		Map.Entry<String, String> ordersProfile = Map.entry("orders-v1.2.yaml", "fit: sport");
		Map<String, String> map = Map.ofEntries(orders, ordersProfile);

		MockEnvironment env = new MockEnvironment();
		env.setProperty("spring.application.name", "orders");
		env.setActiveProfiles("v1.2");
		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, env);

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("color", "blue", "fit", "sport"));
	}

	/**
	 * <pre>
	 *	- file name has an extra dot, "spring.application.name" does not
	 *	- file is still taken, since the part before the first dot matches
	 * </pre>
	 */
	@Test
	void fileNameWithExtraDotIsStillTaken() {

		Map.Entry<String, String> one = Map.entry("one", "1");
		Map.Entry<String, String> ordersOld = Map.entry("orders.old.yaml", "color: blue");
		Map<String, String> map = Map.ofEntries(one, ordersOld);

		MockEnvironment env = new MockEnvironment();
		env.setProperty("spring.application.name", "orders");
		Map<String, Object> result = SourceDataEntriesProcessor.processAllEntries(map, env);

		Assertions.assertThat(result).containsExactlyInAnyOrderEntriesOf(Map.of("one", "1", "color", "blue"));
	}

}
