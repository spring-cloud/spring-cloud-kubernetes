# Running the Integration Tests with Native Images

How to build the images as native images and run the `k8s-client` and `fabric8` integration tests.
The `k8s-client` tests need [four rounds](#there-are-four-rounds-of-tests-that-need-to-run), the native `fabric8` tests have [their own section](#fabric8-tests).
Run everything from the repository root.

## How the tests run

The test code runs on the host, against a K3s cluster started through Testcontainers. The controllers and test applications run as pods in that cluster.

`@NativeClientIntegrationTest` prepares the cluster for a test: namespaces, RBAC, images, and services such as WireMock, BusyBox, Kafka and RabbitMQ. When the test asks for them, it also deploys Configuration Watcher and Discovery Server. `@Fabric8ClientIntegrationTest` does the same job for the `fabric8` tests: namespaces, RBAC, images, WireMock, BusyBox, Istio and Configuration Watcher.

Use `-DtestsToRun` to choose the tests: `'-DtestsToRun=**/*IT.java'` runs every integration test in the module, and a class name instead of `*IT` runs only that one.

## There are four rounds of tests that need to run

Properties and profiles that decide which beans exist must be set when the native image is built. Setting them on the pod is too late. The Configuration Watcher tests need four different sets of beans, so they need four different watcher images. All four use the same image name and tag, so each build replaces the previous one. Finish a round before starting the next.

## Before you start

* **Docker must be running.** It is needed both to build the images and to run K3s.
* **Delete the cached tars after every image build.** The tests save each image as a tar in the Java temporary directory and reuse it, even after the image is rebuilt.

For example:

```
find "$TMPDIR" -maxdepth 1 -name '*:5.1.2-SNAPSHOT.tar' -print -delete
docker ps -aq --filter 'ancestor=rancher/k3s:v1.35.4-k3s1' | xargs docker rm -f
```

The second command removes every container created from that K3s image, so that the next test does not reuse a cluster that still has the old image. If there are none, `docker rm` may complain about missing arguments, which is fine.

* **Check that the image is native.** Most of the tests that deploy an image also pass with a plain JVM image, so a test that passes does not prove that a native image was used:

```shell
docker inspect springcloud/spring-cloud-kubernetes-fabric8-native-image:5.1.2-SNAPSHOT | grep -c 'paketo-buildpacks/native-image'
```

`1` or more means that the image is native, `0` means that it is a JVM image (usually because `-Pnative` was missing from the build). Replace the image name with the one you want to check, and search for the full `paketo-buildpacks/native-image`, because `native-image` alone is also part of a module name.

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

## Fabric8 tests

Two test classes run against a native `fabric8` image. Each one needs its own images.

### Reload, discovery and leader election

Everything this application needs at build time is already in its `application.yaml`, so there is no `spring-boot.aot.jvmArguments` here.

Build the test application:

```shell
mvn -pl ':spring-cloud-kubernetes-fabric8-native-image' -am clean install -Pnative -DskipTests -DskipITs
```

Delete the cached tars and the old K3s container:

```shell
find "$TMPDIR" -maxdepth 1 -name '*:5.1.2-SNAPSHOT.tar' -print -delete
docker ps -aq --filter 'ancestor=rancher/k3s:v1.35.4-k3s1' | xargs docker rm -f
```

Run the test:

```shell
mvn -pl ':spring-cloud-kubernetes-fabric8-native-image' verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/Fabric8NativeImageIT.java'
```

### Mounted ConfigMap and Configuration Watcher

Build the watcher. The one from [Round 1](#round-1-default-images) is fine too, but not the ones from the other rounds:

```shell
mvn -pl ':spring-cloud-kubernetes-configuration-watcher' -am clean install -Pnative -DskipTests -DskipITs '-Dspring-boot.aot.jvmArguments=-Dspring.cloud.kubernetes.secrets.enabled=true -Dspring.cloud.refresh.enabled=false'
```

Build the `reload` test application. The profile must be the one that the test sets on the pod:

```shell
mvn -pl ':spring-cloud-kubernetes-fabric8-client-reload' -am clean install -Pnative -DskipTests -DskipITs '-Dspring-boot.aot.jvmArguments=-Dspring.cloud.kubernetes.secrets.enabled=true -Dspring.profiles.active=configtree'
```

Delete the cached tars and the old K3s container:

```shell
find "$TMPDIR" -maxdepth 1 -name '*:5.1.2-SNAPSHOT.tar' -print -delete
docker ps -aq --filter 'ancestor=rancher/k3s:v1.35.4-k3s1' | xargs docker rm -f
```

Run the test:

```shell
mvn -pl ':spring-cloud-kubernetes-fabric8-client-reload' verify -Pnative '-Dspring-boot.build-image.skip=true' '-DtestsToRun=**/Fabric8ConfigMapConfigTreeIT.java'
```
