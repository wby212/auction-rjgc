package com.example.propertyauction.auction.service;

import com.example.propertyauction.auction.AuctionPricing;
import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.persistence.AuctionMapper;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.auction.persistence.AuctionState;
import com.example.propertyauction.auction.persistence.BidMapper;
import com.example.propertyauction.auction.push.AuctionEvent;
import com.example.propertyauction.auction.push.AuctionEventHub;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 出价服务。三种并发控制方案由 {@link BiddingPolicy#concurrency()} 选择，业务规则（{@link #validateOrReplay}）完全相同：
 * <ul>
 *   <li>方案 A（默认）{@link #placeWithRowLock}：先 SELECT ... FOR UPDATE 锁住场次行，再读时钟、校验、写入。</li>
 *   <li>方案 B {@link #placeWithCompareAndSet}：不加锁读取，用"当前价未变"作为条件更新，失败则在新事务里重读重试。</li>
 *   <li>方案 0 {@link #placeWithoutLock}：不加锁、无条件写入，用来在压测中暴露丢失更新等并发错误。</li>
 * </ul>
 * 延时竞价在写入领先者的同一条 UPDATE 里顺延 end_at；落槌任务加锁后重新读取 end_at，所以不会提前结算。
 */
@Service
public class BidService {
    private final AuctionMapper auctions;
    private final BidMapper bids;
    private final DatabaseClock clock;
    private final AppUserMapper users;
    private final BiddingPolicy policy;
    private final TransactionTemplate transactions;
    private final TransactionTemplate readCommittedTransactions;
    private final AuctionEventHub events;

    public BidService(AuctionMapper auctions, BidMapper bids, DatabaseClock clock, AppUserMapper users,
                      BiddingPolicy policy, PlatformTransactionManager transactionManager, AuctionEventHub events) {
        this.events = events;
        this.auctions = auctions;
        this.bids = bids;
        this.clock = clock;
        this.users = users;
        this.policy = policy;
        this.transactions = new TransactionTemplate(transactionManager);
        // 方案 B 的每次尝试都要看到其他事务已提交的最新价格，因此使用读已提交，且每次重试开启新事务。
        this.readCommittedTransactions = new TransactionTemplate(transactionManager);
        this.readCommittedTransactions.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
    }

    public AcceptedBid placeBid(long auctionId, long bidderId, long amount) {
        return switch (policy.concurrency()) {
            case PESSIMISTIC -> transactions.execute(status -> placeWithRowLock(auctionId, bidderId, amount));
            case OPTIMISTIC -> placeWithCompareAndSet(auctionId, bidderId, amount);
            case NONE -> transactions.execute(status -> placeWithoutLock(auctionId, bidderId, amount));
        };
    }

    /**
     * FR-30：新受理的出价在事务提交后推送给正在看这一场的客户端。只在真正写入了一笔出价时调用：
     * 幂等重试返回的是旧回执（见 {@link #validateOrReplay}），行情没有变化，不经过这里，因此不会重复推送。
     * 调用时处于事务中，推送登记为 afterCommit：回滚（包括外层事务回滚）时不会执行。
     */
    private AcceptedBid announce(AcceptedBid accepted) {
        events.publishAfterCommit(AuctionEvent.bid(accepted));
        return accepted;
    }

    /** 方案 A：行锁。持锁期间完成"读时钟 → 校验 → 插入出价 → 更新领先者/截止时间"。 */
    private AcceptedBid placeWithRowLock(long auctionId, long bidderId, long amount) {
        var auction = auctions.lockById(auctionId);
        // NOW(6) must run after the row lock has been granted.
        LocalDateTime acceptedAt = clock.now();
        var replay = validateOrReplay(auction, bidderId, amount, acceptedAt);
        if (replay != null) {
            return replay;
        }
        String bidderName = requireBidderName(bidderId);
        LocalDateTime endAt = policy.endAfterBid(auction.endAt(), auction.originalEndAt(), acceptedAt);

        long bidId = insertBid(auction, bidderId, amount, acceptedAt, endAt);
        if (auctions.updateLeader(auctionId, amount, bidderId, endAt) != 1) {
            throw new DataIntegrityViolationException("Could not update the leading bid for auction " + auctionId);
        }
        return announce(accepted(bidId, auction, amount, bidderId, bidderName, acceptedAt, endAt));
    }

    /** 方案 B：乐观并发。条件更新成功才算抢到；被抢先时重读最新行情，按同样的规则重新校验。 */
    private AcceptedBid placeWithCompareAndSet(long auctionId, long bidderId, long amount) {
        for (int attempt = 1; ; attempt++) {
            AcceptedBid result = readCommittedTransactions.execute(status -> {
                var auction = auctions.findById(auctionId);
                LocalDateTime acceptedAt = clock.now();
                var replay = validateOrReplay(auction, bidderId, amount, acceptedAt);
                if (replay != null) {
                    return replay;
                }
                String bidderName = requireBidderName(bidderId);
                LocalDateTime endAt = policy.endAfterBid(auction.endAt(), auction.originalEndAt(), acceptedAt);
                if (auctions.updateLeaderIfUnchanged(auctionId, amount, bidderId, endAt, auction.currentPrice()) != 1) {
                    return null;
                }
                long bidId = insertBid(auction, bidderId, amount, acceptedAt, endAt);
                return announce(accepted(bidId, auction, amount, bidderId, bidderName, acceptedAt, endAt));
            });
            if (result != null) {
                return result;
            }
            if (attempt >= policy.optimisticRetries()) {
                throw ApiException.conflict("BID_CONFLICT", "出价人数较多，请刷新行情后重试");
            }
        }
    }

    /** 方案 0：仅供对比实验。读取与写入之间没有任何互斥，并发时会出现丢失更新。 */
    private AcceptedBid placeWithoutLock(long auctionId, long bidderId, long amount) {
        var auction = auctions.findById(auctionId);
        LocalDateTime acceptedAt = clock.now();
        var replay = validateOrReplay(auction, bidderId, amount, acceptedAt);
        if (replay != null) {
            return replay;
        }
        String bidderName = requireBidderName(bidderId);
        LocalDateTime endAt = policy.endAfterBid(auction.endAt(), auction.originalEndAt(), acceptedAt);
        long bidId = insertBid(auction, bidderId, amount, acceptedAt, endAt);
        auctions.updateLeader(auctionId, amount, bidderId, endAt);
        return announce(accepted(bidId, auction, amount, bidderId, bidderName, acceptedAt, endAt));
    }

    /** 三种方案共用的业务规则。 */
    private AcceptedBid validateOrReplay(AuctionState auction, long bidderId, long amount, LocalDateTime acceptedAt) {
        if (auction == null || !auction.status().isVisibleToBidders()) {
            throw ApiException.notFound("AUCTION_NOT_FOUND", "场次不存在或尚未上架");
        }
        if (auction.currentPrice() != null && amount <= auction.currentPrice()) {
            var previous = bids.findAccepted(auction.id(), bidderId, amount);
            if (previous != null) {
                return new AcceptedBid(previous.bidId(), auction.id(), amount,
                        new AuctionSnapshot.Leader(bidderId, previous.bidderName()), previous.acceptedAt(),
                        previous.receiptEndAt(), previous.extended());
            }
        }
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
        BigInteger maximum = AuctionPricing.maximumNextPrice(auction.startPrice(), auction.step(), auction.currentPrice());

        if (BigInteger.valueOf(amount).compareTo(minimum) < 0) {
            throw priceError("PRICE_TOO_LOW", "报价低于最低可报价 " + minimum + " 元", auction.currentPrice(), minimum,maximum);
        }
        if ((amount - auction.startPrice()) % auction.step() != 0) {
            throw priceError("INVALID_STEP", "报价与起拍价的差额必须为加价步长的整数倍", auction.currentPrice(), minimum,maximum);
        }
        if (BigInteger.valueOf(amount).compareTo(maximum) > 0) {
            throw priceError("PRICE_TOO_HIGH", "单次加价不能超过 10 个步长，最高可报 " + maximum + " 元", auction.currentPrice(), minimum,maximum);
        }
        return null;
    }

    private String requireBidderName(long bidderId) {
        String bidderName = users.findUsernameById(bidderId);
        if (bidderName == null) {
            throw new SessionAccessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请先登录");
        }
        return bidderName;
    }

    private long insertBid(AuctionState auction, long bidderId, long amount, LocalDateTime acceptedAt, LocalDateTime endAt) {
        var generated = new GeneratedId();
        bids.insert(generated, auction.id(), bidderId, amount, acceptedAt, endAt, endAt.isAfter(auction.endAt()));
        return generated.getId();
    }

    private static AcceptedBid accepted(long bidId, AuctionState auction, long amount, long bidderId, String bidderName,
                                        LocalDateTime acceptedAt, LocalDateTime endAt) {
        return new AcceptedBid(bidId, auction.id(), amount, new AuctionSnapshot.Leader(bidderId, bidderName), acceptedAt,
                endAt, endAt.isAfter(auction.endAt()));
    }

    private static ApiException priceError(String code, String message, Long currentPrice, BigInteger minimum, BigInteger maximum) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("currentPrice", currentPrice);
        details.put("minNextPrice", minimum);
        details.put("maxNextPrice", maximum);
        return new ApiException(HttpStatus.CONFLICT, code, message, details);
    }

    /**
     * @param endAt    出价后的截止时间（未触发延时竞价时等于原截止时间）
     * @param extended 本次出价是否触发了延时竞价
     */
    public record AcceptedBid(long bidId, long auctionId, long amount, AuctionSnapshot.Leader leader,
                              LocalDateTime acceptedAt, LocalDateTime endAt, boolean extended) {
    }
}
