package com.example.propertyauction.auction.service;

import com.example.propertyauction.auction.AuctionSearch;
import com.example.propertyauction.auction.persistence.AuctionReadMapper;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.auction.persistence.BidMapper;
import com.example.propertyauction.common.web.ApiException;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class AuctionQueryService {
    private final AuctionReadMapper auctions;
    private final BidMapper bids;

    public AuctionQueryService(AuctionReadMapper auctions, BidMapper bids) {
        this.auctions = auctions;
        this.bids = bids;
    }

    public List<AuctionSnapshot> list(AuctionSearch search) {
        return auctions.findVisible(search);
    }

    public AuctionSnapshot detail(long auctionId) {
        var auction = auctions.findVisibleById(auctionId);
        if (auction == null) {
            throw ApiException.notFound("AUCTION_NOT_FOUND", "场次不存在或尚未上架");
        }
        return auction;
    }

    @Transactional(readOnly = true)
    public List<BidMapper.HistoryRow> history(long auctionId) {
        detail(auctionId);
        return bids.history(auctionId);
    }
}
