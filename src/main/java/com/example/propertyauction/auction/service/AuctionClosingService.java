package com.example.propertyauction.auction.service;

import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.persistence.AuctionMapper;
import com.example.propertyauction.common.persistence.DatabaseClock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuctionClosingService {
    private final AuctionMapper auctions;
    private final DatabaseClock clock;

    public AuctionClosingService(AuctionMapper auctions, DatabaseClock clock) {
        this.auctions = auctions;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public boolean closeIfDue(long auctionId) {
        var auction = auctions.lockById(auctionId);
        if (auction == null || auction.status() != AuctionStatus.APPROVED || clock.now().isBefore(auction.endAt())) {
            return false;
        }
        var outcome = auction.leaderId() == null ? AuctionStatus.UNSOLD : AuctionStatus.SOLD;
        if (auctions.recordClose(auctionId, outcome) != 1) {
            throw new DataIntegrityViolationException("Could not record the result for auction " + auctionId);
        }
        return true;
    }
}
