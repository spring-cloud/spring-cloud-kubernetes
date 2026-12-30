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

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import org.apache.commons.logging.Log;
import org.apache.commons.logging.LogFactory;

import org.springframework.core.env.Environment;

import static org.springframework.cloud.kubernetes.commons.config.PropertySourceUtils.KEY_VALUE_TO_PROPERTIES;
import static org.springframework.cloud.kubernetes.commons.config.PropertySourceUtils.PROPERTIES_TO_MAP;
import static org.springframework.cloud.kubernetes.commons.config.PropertySourceUtils.yamlParserGenerator;

/**
 * Processor that extracts data from an input, where input can be a single yaml/properties
 * file.
 *
 * @author Ioannis Canellos
 * @author Ali Shahbour
 * @author Michael Moudatsos
 */
public class SourceDataEntriesProcessor extends ConfigMapPropertySource {

	private static final Log LOG = LogFactory.getLog(SourceDataEntriesProcessor.class);

	private static final Predicate<String> ENDS_IN_EXTENSION = x -> x.endsWith(".yml") || x.endsWith(".yaml")
			|| x.endsWith(".properties");

	public SourceDataEntriesProcessor(SourceData sourceData) {
		super(sourceData.sourceName(), sourceData.sourceData());
	}

	public static Map<String, Object> processAllEntries(Map<String, String> input, Environment environment) {
		return processAllEntries(input, environment, true);
	}

	public static Map<String, Object> processAllEntries(Map<String, String> input, Environment environment,
			boolean includeDefaultProfileData) {

		Set<Map.Entry<String, String>> entrySet = input.entrySet();
		if (entrySet.size() == 1) {
			// we handle the case where the configmap contains a single "file"
			// in this case we don't care what the name of the file is
			Map.Entry<String, String> singleEntry = entrySet.iterator().next();
			String propertyName = singleEntry.getKey();
			String propertyValue = singleEntry.getValue();
			if (propertyName.endsWith(".yml") || propertyName.endsWith(".yaml")) {
				LOG.debug("The single property with name: [" + propertyName + "] will be treated as a yaml file");
				return yamlParserGenerator(environment).apply(propertyValue);
			}
			else if (propertyName.endsWith(".properties")) {
				LOG.debug("The single property with name: [" + propertyName + "] will be treated as a properties file");
				return KEY_VALUE_TO_PROPERTIES.andThen(PROPERTIES_TO_MAP).apply(propertyValue);
			}
		}

		return defaultProcessAllEntries(input, environment, includeDefaultProfileData);
	}

	static List<Map.Entry<String, String>> sorted(Map<String, String> input, Environment environment) {
		return sorted(input, environment, true);
	}

	/**
	 * <pre>
	 * 		we want to sort entries coming from the k8s source in a specific way:
	 *
	 * 	    1. "application.yaml/yml/properties" have to come first
	 * 	       (or the value from spring.application.name)
	 * 	    2. then profile specific entries, like "application-dev.yaml"
	 * 	    3. then plain properties
	 * </pre>
	 */
	static List<Map.Entry<String, String>> sorted(Map<String, String> rawData, Environment environment,
			boolean includeDefaultProfileData) {

		record WeightedEntry(Map.Entry<String, String> entry, int weight) {

		}

		// we pass empty Strings on purpose, the logic here is either the value of
		// "spring.application.name" or literal "application".
		String applicationName = ConfigUtils.getApplicationName(environment, "", "");
		String[] activeProfiles = environment.getActiveProfiles();

		// In some cases we want to include the properties from the default profile along
		// with any properties from any active profiles
		// In this case includeDefaultProfileData will be true or the active profile will
		// be default
		// In the case where includeDefaultProfileData is false we only want to include
		// the properties from the active profiles
		boolean includeDataEntry = includeDefaultProfileData
				|| Arrays.asList(environment.getActiveProfiles()).contains("default");

		// the order here is important, first has to come "application.yaml" and then
		// "application-dev.yaml"
		List<String> orderedFileNames = new ArrayList<>();
		if (includeDataEntry) {
			orderedFileNames.add(applicationName);
		}
		orderedFileNames.addAll(Arrays.stream(activeProfiles).map(profile -> applicationName + "-" + profile).toList());

		int current = orderedFileNames.size() - 1;
		List<WeightedEntry> weightedEntries = new ArrayList<>();

		boolean plainEntriesOnly = rawData.keySet().stream().noneMatch(ENDS_IN_EXTENSION);

		if (plainEntriesOnly) {
			for (Map.Entry<String, String> entry : rawData.entrySet()) {
				weightedEntries.add(new WeightedEntry(entry, ++current));
			}
		}
		else {
			for (Map.Entry<String, String> entry : rawData.entrySet()) {
				String key = entry.getKey();
				if (ENDS_IN_EXTENSION.test(key)) {
					String withoutExtension = key.substring(0, key.lastIndexOf('.'));
					int index = orderedFileNames.indexOf(withoutExtension);
					if (index < 0) {
						// Previously, the name was always cut at the first dot. Fall back to that
						// when the full name does not match, so that files loaded before this
						// change are still loaded, for example "orders.old.yaml" for an
						// application named "orders".
						index = orderedFileNames.indexOf(key.split("\\.", 2)[0]);
					}
					if (index >= 0) {
						weightedEntries.add(new WeightedEntry(entry, index));
					}
					else {
						LOG.warn("entry : " + key + " will be skipped");
					}
				}
				else {
					if (includeDataEntry) {
						weightedEntries.add(new WeightedEntry(entry, ++current));
					}
				}
			}
		}

		return weightedEntries.stream()
			.sorted(Comparator.comparing(WeightedEntry::weight))
			.map(WeightedEntry::entry)
			.toList();
	}

	private static Map<String, Object> defaultProcessAllEntries(Map<String, String> input, Environment environment,
			boolean includeDefaultProfile) {

		List<Map.Entry<String, String>> sortedEntries = sorted(input, environment, includeDefaultProfile);
		Map<String, Object> result = new HashMap<>();
		for (Map.Entry<String, String> entry : sortedEntries) {
			result.putAll(extractProperties(entry.getKey(), entry.getValue(), environment));
		}
		return result;

	}

	private static Map<String, Object> extractProperties(String resourceName, String content, Environment environment) {

		if (ENDS_IN_EXTENSION.test(resourceName)) {

			if (resourceName.endsWith(".properties")) {
				LOG.debug("entry : " + resourceName + " will be treated as a single properties file");
				return KEY_VALUE_TO_PROPERTIES.andThen(PROPERTIES_TO_MAP).apply(content);
			}
			else {
				LOG.debug("entry : " + resourceName + " will be treated as a single yml/yaml file");
				return yamlParserGenerator(environment).apply(content);
			}
		}

		return Collections.singletonMap(resourceName, content);

	}

}
