package com.example.propertyauction.auction.web;

import static com.example.propertyauction.auth.session.SessionRoleConfiguration.USER_ID_ATTRIBUTE;

import com.example.propertyauction.auction.AuctionPricing;
import com.example.propertyauction.auction.AuctionSearch;
import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.AuctionTime;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.auction.persistence.BidMapper;
import com.example.propertyauction.auction.service.AuctionQueryService;
import com.example.propertyauction.auction.service.BidService;
import com.example.propertyauction.common.web.RequestIds;
import com.example.propertyauction.common.web.StrictJsonNumbers;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.annotation.JsonDeserialize;

@RestController
@RequestMapping("/api/auctions")
public class AuctionController {
    private final AuctionQueryService auctions;
    private final BidService bids;

    public AuctionController(AuctionQueryService auctions, BidService bids) {
        this.auctions = auctions;
        this.bids = bids;
    }

    @GetMapping
    public List<AuctionSummary> list(@RequestParam Map<String, String> filters) {
        return auctions.list(AuctionSearch.from(filters)).stream().map(AuctionSummary::from).toList();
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

    @PostMapping("/{auctionId}/bids")
    @ResponseStatus(HttpStatus.CREATED)
    public BidReceipt bid(@RequestAttribute(USER_ID_ATTRIBUTE) long bidderId, @PathVariable("auctionId") long auctionId,
                          @RequestBody @Valid BidForm form) {
        var accepted = bids.placeBid(RequestIds.requirePositive(auctionId, "auctionId"), bidderId, form.amount());
        return new BidReceipt(accepted.bidId(), accepted.auctionId(), accepted.amount(), accepted.leader(),
                AuctionTime.format(accepted.acceptedAt()), AuctionTime.format(accepted.endAt()), accepted.extended());
    }

    public record BidForm(@JsonDeserialize(using = StrictJsonNumbers.LongValue.class)
                          @NotNull(message = "报价不能为空") @Positive(message = "报价必须为正整数元") Long amount) {
    }

    /** endAt 为出价后的截止时间；extended=true 表示本次出价触发了延时竞价。两个字段均为新增，不影响旧客户端。 */
    public record BidReceipt(long bidId, long auctionId, long amount, AuctionSnapshot.Leader leader, String acceptedAt,
                             String endAt, boolean extended) {
    }

    public record AuctionSummary(long auctionId, long listingId, String title, String community, BigDecimal area, String layout,
                                 String imageUrl, String startAt, String endAt, AuctionStatus status,
                                 AuctionStatus.Phase phase, long startPrice, long step, Long currentPrice) {
        static AuctionSummary from(AuctionSnapshot row) {
            return new AuctionSummary(row.auctionId(), row.listingId(), row.title(), row.community(), row.area(), row.layout(),
                    row.imageUrl(), AuctionTime.format(row.startAt()), AuctionTime.format(row.endAt()),
                    row.status(), row.phase(), row.startPrice(), row.step(), row.currentPrice());
        }
    }

    public record AuctionDetail(long auctionId, long listingId, String title, String address, String community, BigDecimal area,
                                String layout, String imageUrl, AuctionStatus status, AuctionStatus.Phase phase,
                                String startAt, String endAt, String serverTime, long startPrice, long step,
                                Long currentPrice, AuctionSnapshot.Leader leader, BigInteger minNextPrice,
                                BigInteger maxNextPrice, AuctionSnapshot.Result result, String sellerName) {
        static AuctionDetail from(AuctionSnapshot row) {
            var phase = row.phase();
            var minimum = phase == AuctionStatus.Phase.OPEN
                    ? AuctionPricing.minimumNextPrice(row.startPrice(), row.step(), row.currentPrice()) : null;
            var maximum = phase == AuctionStatus.Phase.OPEN
                    ? AuctionPricing.maximumNextPrice(row.startPrice(), row.step(), row.currentPrice()) : null;
            return new AuctionDetail(row.auctionId(), row.listingId(), row.title(), row.address(), row.community(), row.area(),
                    row.layout(), row.imageUrl(), row.status(), phase, AuctionTime.format(row.startAt()),
                    AuctionTime.format(row.endAt()), AuctionTime.format(row.serverTime()), row.startPrice(), row.step(),
                    row.currentPrice(), row.leader(), minimum, maximum, row.result(), row.sellerName());
        }
    }

    public record BidHistoryEntry(long bidId, AuctionSnapshot.Leader bidder, long amount, String acceptedAt) {
        static BidHistoryEntry from(BidMapper.HistoryRow row) {
            return new BidHistoryEntry(row.bidId(), new AuctionSnapshot.Leader(row.bidderId(), row.bidderName()),
                    row.amount(), AuctionTime.format(row.acceptedAt()));
        }
    }
}
