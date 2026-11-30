package com.example.propertyauction.auction.web;

import com.example.propertyauction.auction.AuctionPricing;
import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.AuctionTime;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.auction.persistence.BidMapper;
import com.example.propertyauction.auction.service.AuctionQueryService;
import com.example.propertyauction.common.web.RequestIds;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auctions")
public class AuctionController {
    private final AuctionQueryService auctions;

    public AuctionController(AuctionQueryService auctions) {
        this.auctions = auctions;
    }

    @GetMapping
    public List<AuctionSummary> list() {
        return auctions.list().stream().map(AuctionSummary::from).toList();
    }

    @GetMapping("/{auctionId}")
    public AuctionDetail detail(@PathVariable("auctionId") long auctionId) {
        return AuctionDetail.from(auctions.detail(RequestIds.requirePositive(auctionId, "auctionId")));
    }

    @GetMapping("/{auctionId}/bids")
    public List<BidHistoryEntry> history(@PathVariable("auctionId") long auctionId) {
        return auctions.history(RequestIds.requirePositive(auctionId, "auctionId"))
                .stream().map(BidHistoryEntry::from).toList();
    }

    public record AuctionSummary(long auctionId, long listingId, String title, BigDecimal area, String layout,
                                 String imageUrl, String startAt, String endAt, AuctionStatus status,
                                 AuctionStatus.Phase phase, long startPrice, Long currentPrice) {
        static AuctionSummary from(AuctionSnapshot row) {
            return new AuctionSummary(row.auctionId(), row.listingId(), row.title(), row.area(), row.layout(),
                    row.imageUrl(), AuctionTime.format(row.startAt()), AuctionTime.format(row.endAt()),
                    row.status(), row.phase(), row.startPrice(), row.currentPrice());
        }
    }

    public record AuctionDetail(long auctionId, long listingId, String title, String address, BigDecimal area,
                                String layout, String imageUrl, AuctionStatus status, AuctionStatus.Phase phase,
                                String startAt, String endAt, String serverTime, long startPrice, long step,
                                Long currentPrice, AuctionSnapshot.Leader leader, BigInteger minNextPrice,
                                AuctionSnapshot.Result result) {
        static AuctionDetail from(AuctionSnapshot row) {
            var phase = row.phase();
            var minimum = phase == AuctionStatus.Phase.OPEN
                    ? AuctionPricing.minimumNextPrice(row.startPrice(), row.step(), row.currentPrice()) : null;
            return new AuctionDetail(row.auctionId(), row.listingId(), row.title(), row.address(), row.area(),
                    row.layout(), row.imageUrl(), row.status(), phase, AuctionTime.format(row.startAt()),
                    AuctionTime.format(row.endAt()), AuctionTime.format(row.serverTime()), row.startPrice(), row.step(),
                    row.currentPrice(), row.leader(), minimum, row.result());
        }
    }

    public record BidHistoryEntry(long bidId, AuctionSnapshot.Leader bidder, long amount, String acceptedAt) {
        static BidHistoryEntry from(BidMapper.HistoryRow row) {
            return new BidHistoryEntry(row.bidId(), new AuctionSnapshot.Leader(row.bidderId(), row.bidderName()),
                    row.amount(), AuctionTime.format(row.acceptedAt()));
        }
    }
}
