# Running the Kubernetes Client Integration Tests with Native Images

How to build the controller images as native images and run every `k8s-client` integration test.
Run everything from the repository root.

## How the tests run

The test code runs on the host, against a K3s cluster started through Testcontainers. The controllers and test applications run as pods in that cluster.

`@NativeClientIntegrationTest` prepares the cluster for a test: namespaces, RBAC, images, and services such as WireMock, BusyBox, Kafka and RabbitMQ. When the test asks for them, it also deploys Configuration Watcher and Discovery Server.

Use `-DtestsToRun` to choose the tests: `'-DtestsToRun=**/*IT.java'` runs every integration test in the module, and a class name instead of `*IT` runs only that one.

## There are four rounds of tests that need to run

Properties and profiles that decide which beans exist must be set when the native image is built. Setting them on the pod is too late. The Configuration Watcher tests need four different sets of beans, so they need four different watcher images. All four use the same image name and tag, so each build replaces the previous one. Finish a round before starting the next.

## Before you start

* **Delete the cached tars after every image build.** The tests save each image as a tar in the Java temporary directory and reuse it, even after the image is rebuilt.

For example:

```
find "$TMPDIR" -maxdepth 1 -name '*:5.1.2-SNAPSHOT.tar' -print -delete
docker ps -aq --filter 'ancestor=rancher/k3s:v1.35.4-k3s1' | xargs docker rm -f
```

## Round 1: default images

Build the three controllers:

```shell
mvn -pl ':spring-cloud-kubernetes-configuration-watcher,:spring-cloud-kubernetes-discoveryserver,:spring-cloud-kubernetes-configserver' -am clean install -Pnative -DskipTests -DskipITs '-Dspring-boot.aot.jvmArguments=-Dspring.cloud.kubernetes.secrets.enabled=true -Dspring.cloud.refresh.enabled=false -Dspring.cloud.kubernetes.http.discovery.catalog.watcher.enabled=true'
```

Build the `reload` test application:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-reload' -am clean install -Pnative -DskipTests -DskipITs '-Dspring-boot.aot.jvmArguments=-Dspring.cloud.kubernetes.secrets.enabled=true -Dspring.profiles.active=mount'
```

Delete the cached tars:

```shell
find "$TMPDIR" -maxdepth 1 -name '*:5.1.2-SNAPSHOT.tar' -print -delete
```

Configuration Watcher:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-configuration-watcher' -am verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/ActuatorRefreshMultipleNamespacesIT.java'
```

Discovery Server:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-discovery-server' -am verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/DiscoveryServerClientIT.java'
```

Config Server:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-configserver' -am verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/ConfigServerNativeIT.java'
```

Reload:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-reload' -am verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/K8sClientConfigMapConfigTreeIT.java'
```

## Round 2: watcher with HA

Build the watcher:

```shell
mvn -pl ':spring-cloud-kubernetes-configuration-watcher' -am clean install -Pnative -DskipTests -DskipITs '-Dspring-boot.aot.jvmArguments=-Dspring.cloud.kubernetes.secrets.enabled=true -Dspring.cloud.refresh.enabled=false -Dspring.cloud.kubernetes.configuration.watcher.ha.enabled=true'
```

Delete the cached tars:

```shell
find "$TMPDIR" -maxdepth 1 -name '*:5.1.2-SNAPSHOT.tar' -print -delete
```

Run the test:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-configuration-watcher' -am verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/KubernetesClientConfigurationWatcherHaIT.java'
```

## Round 3: watcher with Kafka

Build the watcher:

```shell
mvn -pl ':spring-cloud-kubernetes-configuration-watcher' -am clean install -Pnative -DskipTests -DskipITs '-Dspring-boot.aot.jvmArguments=-Dspring.cloud.kubernetes.secrets.enabled=true -Dspring.cloud.refresh.enabled=false -Dspring.profiles.active=bus-kafka'
```

Build the test application without `-Pnative`, so that it is a JVM image:

```shell
mvn -pl ':kafka-configmap-app' -am clean install -DskipTests -DskipITs
```

Delete the cached tars:

```shell
find "$TMPDIR" -maxdepth 1 -name '*:5.1.2-SNAPSHOT.tar' -print -delete
```

Run the test:

```shell
mvn -pl ':kafka-configmap-test-app' -am verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/ConfigurationWatcherBusKafkaIT.java'
```

## Round 4: watcher with RabbitMQ

Build the watcher:

```shell
mvn -pl ':spring-cloud-kubernetes-configuration-watcher' -am clean install -Pnative -DskipTests -DskipITs '-Dspring-boot.aot.jvmArguments=-Dspring.cloud.kubernetes.secrets.enabled=true -Dspring.cloud.refresh.enabled=false -Dspring.profiles.active=bus-amqp'
```

Build the test application without `-Pnative`, so that it is a JVM image:

```shell
mvn -pl ':rabbitmq-secret-app' -am clean install -DskipTests -DskipITs
```

Delete the cached tars:

```shell
find "$TMPDIR" -maxdepth 1 -name '*:5.1.2-SNAPSHOT.tar' -print -delete
```

Run the test:

```shell
mvn -pl ':rabbitmq-secret-test-app' -am verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/ConfigurationWatcherBusAmqpIT.java'
```

## Plain JVM tests

These test classes run the code under test in the test JVM. They need none of the images above and do not test a native image.

Catalog watcher:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-catalog-watcher' -am verify '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/*IT.java'
```

Discovery:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-discovery' -am verify '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/*IT.java'
```

Leader election:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-leader-election' -am verify '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/*IT.java'
```

Reload:

```shell
mvn -pl ':spring-cloud-kubernetes-k8s-client-reload' -am verify '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/K8sClientConfigMapLabelEventTriggeredIT.java'
```
