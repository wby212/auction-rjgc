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
    private final AuctionSearchCache searchCache;

    public AuctionQueryService(AuctionReadMapper auctions, BidMapper bids, AuctionSearchCache searchCache) {
        this.auctions = auctions;
        this.bids = bids;
        this.searchCache = searchCache;
    }

    public List<AuctionSnapshot> list(AuctionSearch search) {
        if (!searchCache.enabled()) {
            return auctions.findVisible(search);
        }

        // The revision changes in the same MySQL transaction as publishing or withdrawal.
        // A delayed cache fill can therefore only write to its original revision.
        String key = searchCache.key(auctions.catalogRevision(), search);
        var cached = searchCache.getIds(key);
        if (cached.isPresent()) {
            var ids = cached.get();
            return ids.isEmpty() ? List.of() : auctions.findVisibleByIds(ids);
        }

        var results = auctions.findVisible(search);
        searchCache.putIds(key, results.stream().map(AuctionSnapshot::auctionId).toList());
        return results;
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
