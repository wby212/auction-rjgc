package com.example.propertyauction.auction.service;

import com.example.propertyauction.auction.persistence.AuctionMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(prefix = "auction.closing", name = "enabled", havingValue = "true", matchIfMissing = true)
public class AuctionClosingJob {
    private static final Logger logger = LoggerFactory.getLogger(AuctionClosingJob.class);

    private final AuctionMapper auctions;
    private final AuctionClosingService closing;

    public AuctionClosingJob(AuctionMapper auctions, AuctionClosingService closing) {
        this.auctions = auctions;
        this.closing = closing;
    }

    @Scheduled(fixedDelayString = "${auction.closing.interval-ms:1000}")
    public void closeDueAuctions() {
        for (long id : auctions.findDueIds()) {
            try {
                closing.closeIfDue(id);
            } catch (RuntimeException exception) {
                logger.error("Could not close auction {}", id, exception);
            }
        }
    }
}
