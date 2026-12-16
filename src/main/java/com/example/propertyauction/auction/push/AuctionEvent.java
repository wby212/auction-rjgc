package com.example.propertyauction.auction.push;

import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.AuctionTime;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.auction.service.BidService.AcceptedBid;

/**
 * 推送给竞价页的场次变化（FR-30）。客户端收到后重新拉取详情与出价记录即可，字段只是为了少一次请求、便于调试。
 *
 * @param type         bid（有新的领先出价）/ closed（已落槌）/ withdrawn（已撤销发布）
 * @param status       事件发生后的场次状态
 * @param currentPrice 当前价；closed 时为成交价，流拍为 null
 * @param leader       领先者；closed 时为买受人，流拍为 null
 * @param endAt        最新截止时间（延时竞价后会变化）
 * @param extended     本次出价是否触发了延时竞价
 */
public record AuctionEvent(String type, long auctionId, AuctionStatus status, Long currentPrice,
                           AuctionSnapshot.Leader leader, String endAt, boolean extended) {

    public static AuctionEvent bid(AcceptedBid bid) {
        return new AuctionEvent("bid", bid.auctionId(), AuctionStatus.APPROVED, bid.amount(), bid.leader(),
                AuctionTime.format(bid.endAt()), bid.extended());
    }

    public static AuctionEvent closed(long auctionId, AuctionStatus outcome, Long finalPrice) {
        return new AuctionEvent("closed", auctionId, outcome, finalPrice, null, null, false);
    }

    public static AuctionEvent withdrawn(long auctionId) {
        return new AuctionEvent("withdrawn", auctionId, AuctionStatus.WITHDRAWN, null, null, null, false);
    }
}
