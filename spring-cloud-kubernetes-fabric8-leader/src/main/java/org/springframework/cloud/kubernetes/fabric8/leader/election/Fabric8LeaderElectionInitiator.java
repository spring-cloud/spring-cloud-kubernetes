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

package org.springframework.cloud.kubernetes.fabric8.leader.election;

import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.BooleanSupplier;

import io.fabric8.kubernetes.client.KubernetesClient;
import io.fabric8.kubernetes.client.extended.leaderelection.LeaderElectionConfig;

import org.springframework.cloud.kubernetes.commons.leader.election.LeaderElectionProperties;
import org.springframework.cloud.kubernetes.commons.leader.election.PodReadyRunner;
import org.springframework.context.SmartLifecycle;
import org.springframework.core.log.LogAccessor;

import static java.util.concurrent.Executors.newSingleThreadExecutor;
import static org.springframework.cloud.kubernetes.commons.leader.election.LeaderElectionInitiatorUtil.attachReadinessLoggerPipeline;
import static org.springframework.cloud.kubernetes.commons.leader.election.LeaderElectionInitiatorUtil.blockReadinessCheck;
import static org.springframework.cloud.kubernetes.commons.leader.election.LeaderElectionInitiatorUtil.shutDownExecutor;
import static org.springframework.cloud.kubernetes.commons.leader.election.LeaderElectionInitiatorUtil.sleep;

/**
 * @author wind57
 */
final class Fabric8LeaderElectionInitiator implements SmartLifecycle {

	private static final LogAccessor LOG = new LogAccessor(Fabric8LeaderElectionInitiator.class);

	private final PodReadyRunner podReadyRunner;

	private final String candidateIdentity;

	private final KubernetesClient fabric8KubernetesClient;

	private final LeaderElectionConfig leaderElectionConfig;

	private final LeaderElectionProperties leaderElectionProperties;

	private final boolean waitForPodReady;

	private final BooleanSupplier podReadySupplier;

	private volatile CompletableFuture<Void> podReadyFuture;

	private volatile CompletableFuture<?> leaderFuture;

	private volatile boolean running;

	private ExecutorService podReadyWaitingExecutor;

	Fabric8LeaderElectionInitiator(String candidateIdentity, String candidateNamespace,
			KubernetesClient fabric8KubernetesClient, LeaderElectionConfig leaderElectionConfig,
			LeaderElectionProperties leaderElectionProperties, BooleanSupplier podReadySupplier) {
		this.candidateIdentity = candidateIdentity;
		this.fabric8KubernetesClient = fabric8KubernetesClient;
		this.leaderElectionConfig = leaderElectionConfig;
		this.leaderElectionProperties = leaderElectionProperties;
		this.waitForPodReady = leaderElectionProperties.waitForPodReady();
		this.podReadySupplier = podReadySupplier;

		this.podReadyRunner = new PodReadyRunner(candidateIdentity, candidateNamespace);
	}

	/**
	 * <pre>
	 * 	We first try to see if we need to wait for the pod to be ready
	 * 	before starting the leader election process.
	 * </pre>
	 *
	 */
	@Override
	public synchronized void start() {
		if (running) {
			return;
		}

		running = true;
		podReadyWaitingExecutor = newSingleThreadExecutor(
				runnable -> new Thread(runnable, "Fabric8LeaderElectionInitiator-" + candidateIdentity));

		LOG.info(() -> "starting leader initiator : " + candidateIdentity);

		// wait until the pod is ready
		if (waitForPodReady) {
			LOG.info(() -> "will wait until pod " + candidateIdentity + " is ready");
			podReadyFuture = podReadyRunner.podReady(podReadySupplier);
		}
		else {
			podReadyFuture = CompletableFuture.completedFuture(null);
		}

		// wait in a different thread until the pod is ready
		// and don't block the main application from starting
		podReadyWaitingExecutor.execute(() -> {
			try {
				if (waitForPodReady) {
					CompletableFuture<?> ready = attachReadinessLoggerPipeline(podReadyFuture, candidateIdentity);
					blockReadinessCheck(ready);
					startLeaderElection();
				}
				else {
					startLeaderElection();
				}
			}
			catch (Exception e) {
				if (running) {
					LOG.error(e, () -> "failure : " + e.getMessage());
				}
			}
		});

	}

	@Override
	public synchronized void stop() {
		if (!running) {
			return;
		}

		running = false;
		LOG.info(() -> "stopping leader initiator : " + candidateIdentity);

		if (podReadyFuture != null && !podReadyFuture.isDone()) {
			// if the task is not running, this has no effect.
			// if the task is running, calling this will also make sure
			// that the caching executor will shut down too.
			LOG.debug(() -> "podReadyFuture will be canceled for : " + candidateIdentity);
			podReadyFuture.cancel(true);
		}

		if (!podReadyWaitingExecutor.isShutdown()) {
			shutDownExecutor(podReadyWaitingExecutor, candidateIdentity);
		}

		if (leaderFuture != null) {
			// needed to release the lock, in case we are holding it.
			// fabric8 internally expects this one to be called
			LOG.debug(() -> "leaderFuture will be canceled for : " + candidateIdentity);
			leaderFuture.cancel(true);
		}
	}

	@Override
	public boolean isRunning() {
		return running;
	}

	// needed for testing only
	CompletableFuture<?> leaderFeature() {
		return leaderFuture;
	}

	private void startLeaderElection() {
		if (!running) {
			return;
		}

		leaderFuture = fabric8KubernetesClient.leaderElector().withConfig(leaderElectionConfig).build().start();

		leaderFuture.whenComplete((ok, error) -> {

			if (error != null) {
				// only we have a reference to leaderFuture; and if it is canceled, it is
				// only possible from our own preDestroy
				if (error instanceof CancellationException) {
					LOG.info(() -> "cancel was called on the leader initiator : " + candidateIdentity);
					LOG.info(() -> "terminating leadership for : " + candidateIdentity);
				}
				else {
					LOG.warn(() -> "leader failed with : " + error.getMessage());
					if (leaderElectionProperties.restartOnFailure() && running) {
						LOG.info(() -> "will restart leader election for : " + candidateIdentity);
						sleep(leaderElectionProperties);
						restartLeaderElection();
					}
					else {
						LOG.warn(() -> "leader election is over for : " + candidateIdentity);
					}
				}
			}
			else {
				// ok is always null; since it does not represent anything, it just passes
				// the state further
				LOG.info(() -> "leaderFuture finished normally, will re-start it for : " + candidateIdentity);
				restartLeaderElection();
			}
		});

		try {
			leaderFuture.get();
		}
		catch (Exception e) {
			LOG.warn(() -> "leader election failed for : " + candidateIdentity);
		}

	}

	/**
	 * Requests another election. When an election ends while Spring is stopping this
	 * initiator, either method may get the lock first:
	 * <ul>
	 * <li>If {@link #stop()} goes first, this method sees {@code running == false} and
	 * skips the restart.</li>
	 * <li>If this method goes first, it submits the task before shutdown. Then
	 * {@link #stop()} sets {@code running} to {@code false}, and a queued task exits when
	 * it checks that flag.</li>
	 * </ul>
	 */
	private synchronized void restartLeaderElection() {
		if (running) {
			podReadyWaitingExecutor.execute(this::startLeaderElection);
		}
	}

}
