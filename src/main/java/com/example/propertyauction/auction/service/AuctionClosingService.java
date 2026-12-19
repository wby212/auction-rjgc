package com.example.propertyauction.auction.service;

import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.persistence.AuctionMapper;
import com.example.propertyauction.auction.push.AuctionEvent;
import com.example.propertyauction.auction.push.AuctionEventHub;
import com.example.propertyauction.common.persistence.DatabaseClock;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuctionClosingService {
    private final AuctionMapper auctions;
    private final DatabaseClock clock;
    private final AuctionEventHub events;

    public AuctionClosingService(AuctionMapper auctions, DatabaseClock clock, AuctionEventHub events) {
        this.auctions = auctions;
        this.clock = clock;
        this.events = events;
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
        // FR-30：落槌事务提交后通知竞价页，不必等下一次轮询。
        events.publishAfterCommit(AuctionEvent.closed(auctionId, outcome,
                outcome == AuctionStatus.SOLD ? auction.currentPrice() : null));
        return true;
    }
}
