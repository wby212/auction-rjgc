package com.example.propertyauction.listing.service;

import com.example.propertyauction.auction.AuctionSearch;
import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.persistence.AuctionMapper;
import com.example.propertyauction.auction.persistence.AuctionReadMapper;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.auction.push.AuctionEvent;
import com.example.propertyauction.auction.push.AuctionEventHub;
import com.example.propertyauction.common.persistence.DatabaseClock;
import com.example.propertyauction.common.web.ApiException;
import com.example.propertyauction.listing.web.ReviewForm;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ReviewService {
    private final AuctionMapper auctions;
    private final AuctionReadMapper auctionViews;
    private final DatabaseClock clock;
    private final AuctionEventHub events;

    public ReviewService(AuctionMapper auctions, AuctionReadMapper auctionViews, DatabaseClock clock,
                         AuctionEventHub events) {
        this.auctions = auctions;
        this.auctionViews = auctionViews;
        this.clock = clock;
        this.events = events;
    }

    public List<AuctionSnapshot> findPending(AuctionSearch search) {
        return auctionViews.findPending(search);
    }

    @Transactional
    public Decision decide(long auctionId, ReviewForm form) {
        AuctionStatus status = switch (form.decision()) {
            case "APPROVE" -> AuctionStatus.APPROVED;
            case "REJECT" -> AuctionStatus.REJECTED;
            default -> throw ApiException.invalid("decision", "审核决定必须为 APPROVE 或 REJECT");
        };
        String reason = status == AuctionStatus.REJECTED ? form.reason() : null;
        if (status == AuctionStatus.REJECTED && (reason == null || reason.isBlank())) {
            throw ApiException.invalid("reason", "驳回时必须填写原因");
        }

        var auction = auctions.lockById(auctionId);
        if (auction == null) {
            throw ApiException.notFound("AUCTION_NOT_FOUND", "场次不存在");
        }
        if (auction.status() != AuctionStatus.PENDING) {
            throw ApiException.conflict("REVIEW_NOT_PENDING", "只有待审场次可以审核");
        }
        if (status == AuctionStatus.APPROVED && !auction.startAt().isAfter(clock.now())) {
            throw ApiException.conflict("START_TIME_PASSED", "已到达开始时间，请驳回后重新排期");
        }
        auctions.recordReview(auctionId, status, reason);
        return new Decision(auctionId, status, reason);
    }

    @Transactional
    public Decision unpublish(long auctionId) {
        var auction = auctions.lockById(auctionId);
        if (auction == null) {
            throw ApiException.notFound("AUCTION_NOT_FOUND", "场次不存在");
        }
        if (auction.status() != AuctionStatus.APPROVED) {
            throw ApiException.conflict("AUCTION_NOT_PUBLISHED", "只有已上架且未落槌的场次可以撤销发布");
        }
        // BUG-01：截止时间一到，场次结果只能由落槌任务结算为 SOLD 或 UNSOLD。
        // 状态仍是 APPROVED 只说明落槌任务还没轮到它，不能据此撤销。
        // 时间取数据库 NOW(6)，并在行锁之后读取，与出价、落槌使用同一时钟和同一把锁。
        if (!clock.now().isBefore(auction.endAt())) {
            throw ApiException.conflict("AUCTION_ENDED", "场次已截止，等待系统落槌，不能撤销发布");
        }
        auctions.recordReview(auctionId, AuctionStatus.WITHDRAWN, null);
        events.publishAfterCommit(AuctionEvent.withdrawn(auctionId)); // FR-30：正在看这一场的竞买人立即得知已撤销
        return new Decision(auctionId, AuctionStatus.WITHDRAWN, null);
    }

    public record Decision(long auctionId, AuctionStatus status, String rejectReason) {
    }
}
