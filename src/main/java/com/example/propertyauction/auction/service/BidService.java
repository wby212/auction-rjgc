package com.example.propertyauction.auction.service;

import com.example.propertyauction.auction.AuctionPricing;
import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.persistence.AuctionMapper;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.auction.persistence.BidMapper;
import com.example.propertyauction.auth.persistence.AppUserMapper;
import com.example.propertyauction.auth.session.SessionAccessException;
import com.example.propertyauction.common.persistence.DatabaseClock;
import com.example.propertyauction.common.persistence.GeneratedId;
import com.example.propertyauction.common.web.ApiException;
import java.math.BigInteger;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class BidService {
    private final AuctionMapper auctions;
    private final BidMapper bids;
    private final DatabaseClock clock;
    private final AppUserMapper users;

    public BidService(AuctionMapper auctions, BidMapper bids, DatabaseClock clock, AppUserMapper users) {
        this.auctions = auctions;
        this.bids = bids;
        this.clock = clock;
        this.users = users;
    }

    @Transactional
    public AcceptedBid placeBid(long auctionId, long bidderId, long amount) {
        var auction = auctions.lockById(auctionId);
        if (auction == null || !auction.status().isVisibleToBidders()) {
            throw ApiException.notFound("AUCTION_NOT_FOUND", "场次不存在或尚未上架");
        }

        // An auction's accepted prices strictly increase, so a bidder cannot submit the same price twice.
        if (auction.currentPrice() != null && amount <= auction.currentPrice()) {
            var previous = bids.findAccepted(auctionId, bidderId, amount);
            if (previous != null) {
                return new AcceptedBid(previous.bidId(), auctionId, previous.amount(),
                        new AuctionSnapshot.Leader(previous.bidderId(), previous.bidderName()), previous.acceptedAt());
            }
        }

        // NOW(6) must run after the row lock has been granted.
        LocalDateTime acceptedAt = clock.now();
        if (auction.status() != AuctionStatus.APPROVED || !acceptedAt.isBefore(auction.endAt())) {
            throw ApiException.conflict("ENDED", "场次已截止");
        }
        if (acceptedAt.isBefore(auction.startAt())) {
            throw ApiException.conflict("NOT_STARTED", "场次尚未开始");
        }
        if (auction.leaderId() != null && auction.leaderId() == bidderId) {
            throw ApiException.conflict("ALREADY_LEADING", "当前账号已是领先者");
        }

        BigInteger minimum = AuctionPricing.minimumNextPrice(auction.startPrice(), auction.step(), auction.currentPrice());
        if (BigInteger.valueOf(amount).compareTo(minimum) < 0) {
            throw priceError("PRICE_TOO_LOW", "报价低于最低可报价 " + minimum + " 元", auction.currentPrice(), minimum);
        }
        if ((amount - auction.startPrice()) % auction.step() != 0) {
            throw priceError("INVALID_STEP", "报价与起拍价的差额必须为加价步长的整数倍", auction.currentPrice(), minimum);
        }

        String bidderName = users.findUsernameById(bidderId);
        if (bidderName == null) {
            throw new SessionAccessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请先登录");
        }
        var generated = new GeneratedId();
        bids.insert(generated, auctionId, bidderId, amount, acceptedAt);
        long bidId = generated.getId();
        if (auctions.updateLeader(auctionId, amount, bidderId) != 1) {
            throw new DataIntegrityViolationException("Could not update the leading bid for auction " + auctionId);
        }
        return new AcceptedBid(bidId, auctionId, amount, new AuctionSnapshot.Leader(bidderId, bidderName), acceptedAt);
    }

    private static ApiException priceError(String code, String message, Long currentPrice, BigInteger minimum) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("currentPrice", currentPrice);
        details.put("minNextPrice", minimum);
        return new ApiException(HttpStatus.CONFLICT, code, message, details);
    }

    public record AcceptedBid(long bidId, long auctionId, long amount, AuctionSnapshot.Leader leader,
                              LocalDateTime acceptedAt) {
    }
}
