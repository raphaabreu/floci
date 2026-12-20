package io.floci.aws.services.aps;

import io.floci.aws.services.aps.model.Scraper;

import java.util.Optional;

/**
 * Runs the scrapers' collectors: {@link ScraperCollectorManager} with Docker, a fake in the service's tests. Every call
 * comes from the scraper service's one lifecycle thread.
 */
interface ScraperCollectors {

    /**
     * Starts the collector of {@code scraper} of {@code accountId} in {@code region}, in place of one it runs, and keeps
     * the collector's subnet and address on {@code scraper}.
     *
     * @return empty once it runs, or once there is nothing for it to run against, a source cluster without an API server
     *         as in EKS's metadata-only mode; else why it cannot run, which leaves no collector running
     */
    Optional<String> start(String accountId, String region, Scraper scraper);

    /** Stops the scraper's collector and gives back its address; nothing when it runs none. */
    void stop(String accountId, String region, Scraper scraper);

    /** Whether a collector of the scraper whose ARN is {@code scraperArn} runs. */
    boolean runs(String scraperArn);

    /** Gives every running collector a new session file and cluster token when the ones it has near their end. */
    void refresh();
}
