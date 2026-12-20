package io.floci.aws.services.ecs;

import io.floci.aws.testing.RestAssuredJsonUtils;
import io.quarkus.test.junit.QuarkusTest;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;

@QuarkusTest
class EcsTaskDefinitionRevisionIntegrationTest {

    private static final String TARGET = "AmazonEC2ContainerServiceV20141113";
    private static final int REGISTRATIONS = 24;

    @BeforeAll
    static void configure() {
        RestAssuredJsonUtils.configureAwsContentTypes();
    }

    @Test
    void concurrentRegistrationsInOneFamilyGetDistinctRevisionsAndAllAreKept() throws Exception {
        String family = "revision-race-" + System.nanoTime();
        String body = "{\"family\":\"" + family + "\",\"containerDefinitions\":"
                + "[{\"name\":\"app\",\"image\":\"busybox\",\"memory\":64}]}";
        ExecutorService pool = Executors.newFixedThreadPool(REGISTRATIONS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        try {
            for (int i = 0; i < REGISTRATIONS; i++) {
                Callable<Integer> register = () -> {
                    start.await();
                    return RestAssuredJsonUtils.awsAction(TARGET, "RegisterTaskDefinition", body)
                            .then().statusCode(200)
                            .extract().jsonPath().getInt("taskDefinition.revision");
                };
                results.add(pool.submit(register));
            }
            start.countDown();
            Set<Integer> revisions = new TreeSet<>();
            for (Future<Integer> result : results) {
                revisions.add(result.get(60, TimeUnit.SECONDS));
            }

            Set<Integer> expected = IntStream.rangeClosed(1, REGISTRATIONS).boxed()
                    .collect(Collectors.toCollection(TreeSet::new));
            assertEquals(expected, revisions);
            List<String> listed = RestAssuredJsonUtils.awsAction(TARGET, "ListTaskDefinitions",
                            "{\"familyPrefix\":\"" + family + "\",\"maxResults\":100}")
                    .then().statusCode(200)
                    .extract().jsonPath().getList("taskDefinitionArns", String.class);
            assertEquals(REGISTRATIONS, listed.size());
        } finally {
            pool.shutdownNow();
        }
    }
}
