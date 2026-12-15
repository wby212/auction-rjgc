package com.example.propertyauction.auction.service;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 出价相关的可配置规则：并发控制方案与延时竞价（防狙击）。
 *
 * <pre>
 * auction.bidding.concurrency          pessimistic（默认，方案 A：行锁）
 *                                      optimistic（方案 B：条件更新 + 重试）
 *                                      none（方案 0：不加锁，仅用于并发对比实验）
 * auction.bidding.optimistic-retries   方案 B 的最大尝试次数，默认 5
 * auction.anti-sniping.enabled         是否启用延时竞价，默认 false（application.yml 中开启）
 * auction.anti-sniping.window-seconds  截止前多少秒内的出价触发延时，默认 300
 * auction.anti-sniping.extension-seconds 触发后截止时间 = 出价时间 + 该秒数，默认 300（FR-26）
 * auction.anti-sniping.max-total-extension-seconds 单场累计顺延上限，默认 7200 即 2 小时（FR-27）
 * </pre>
 */
@Component
public class BiddingPolicy {
    private static final Logger logger = LoggerFactory.getLogger(BiddingPolicy.class);

    public enum Concurrency {
        /** 方案 A：SELECT ... FOR UPDATE 行锁，校验与写入串行化。 */
        PESSIMISTIC,
        /** 方案 B：不加锁读取，UPDATE ... WHERE current_price 未变化 时才写入，失败重读重试。 */
        OPTIMISTIC,
        /** 方案 0：不加锁、不做条件更新。存在丢失更新，只能用于对比实验。 */
        NONE
    }

    private final Concurrency concurrency;
    private final int optimisticRetries;
    private final boolean antiSniping;
    private final Duration window;
    private final Duration extension;
    private final Duration maxTotalExtension;

    public BiddingPolicy(@Value("${auction.bidding.concurrency:pessimistic}") String concurrency,
                         @Value("${auction.bidding.optimistic-retries:5}") int optimisticRetries,
                         @Value("${auction.anti-sniping.enabled:false}") boolean antiSniping,
                         @Value("${auction.anti-sniping.window-seconds:300}") long windowSeconds,
                         @Value("${auction.anti-sniping.extension-seconds:300}") long extensionSeconds,
                         @Value("${auction.anti-sniping.max-total-extension-seconds:7200}") long maxTotalSeconds) {
        this.concurrency = Concurrency.valueOf(concurrency.trim().toUpperCase(Locale.ROOT));
        if (optimisticRetries < 1 || windowSeconds < 0 || extensionSeconds < 0 || maxTotalSeconds < 0) {
            throw new IllegalArgumentException("Bidding policy values must be positive");
        }
        this.optimisticRetries = optimisticRetries;
        this.antiSniping = antiSniping;
        this.window = Duration.ofSeconds(windowSeconds);
        this.extension = Duration.ofSeconds(extensionSeconds);
        this.maxTotalExtension = Duration.ofSeconds(maxTotalSeconds);
        if (this.concurrency == Concurrency.NONE) {
            logger.warn("auction.bidding.concurrency=none: bids are NOT serialized. Use only for experiments.");
        }
        logger.info("Bidding policy: concurrency={}, antiSniping={}, window={}s, extension={}s, maxTotal={}s",
                this.concurrency, antiSniping, windowSeconds, extensionSeconds, maxTotalSeconds);
    }

    public Concurrency concurrency() {
        return concurrency;
    }

    public int optimisticRetries() {
        return optimisticRetries;
    }

    /**
     * 延时竞价：出价时间距截止不超过窗口时，截止时间顺延为"出价时间 + 延时"，但不超过
     * "原定截止时间 + 累计上限"；否则保持不变。截止时间只会变晚，不会提前。
     *
     * @param endAt         当前截止时间
     * @param originalEndAt 首次顺延前的原定截止时间；从未顺延时为 null，此时原定截止时间就是 endAt
     * @param acceptedAt    出价受理时间（数据库时钟）
     */
    public LocalDateTime endAfterBid(LocalDateTime endAt, LocalDateTime originalEndAt, LocalDateTime acceptedAt) {
        if (!antiSniping || Duration.between(acceptedAt, endAt).compareTo(window) > 0) {
            return endAt;
        }
        LocalDateTime cap = (originalEndAt != null ? originalEndAt : endAt).plus(maxTotalExtension);
        LocalDateTime extended = acceptedAt.plus(extension);
        if (extended.isAfter(cap)) {
            extended = cap;
        }
        return extended.isAfter(endAt) ? extended : endAt;
    }
}
