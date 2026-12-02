package com.example.propertyauction.listing.service;

import com.example.propertyauction.auction.AuctionSearch;
import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.AuctionTerms;
import com.example.propertyauction.auction.AuctionTime;
import com.example.propertyauction.auction.persistence.AuctionMapper;
import com.example.propertyauction.auction.persistence.AuctionReadMapper;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.auth.session.SessionAccessException;
import com.example.propertyauction.common.persistence.DatabaseClock;
import com.example.propertyauction.common.persistence.GeneratedId;
import com.example.propertyauction.common.web.ApiException;
import com.example.propertyauction.listing.persistence.ListingMapper;
import com.example.propertyauction.listing.web.ListingForm;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ListingService {
    private final ListingMapper listings;
    private final AuctionMapper auctions;
    private final AuctionReadMapper auctionViews;
    private final DatabaseClock clock;

    public ListingService(ListingMapper listings, AuctionMapper auctions, AuctionReadMapper auctionViews,
                          DatabaseClock clock) {
        this.listings = listings;
        this.auctions = auctions;
        this.auctionViews = auctionViews;
        this.clock = clock;
    }

    @Transactional
    public Submitted submit(long sellerId, ListingForm form) {
        AuctionTerms terms = validatedTerms(form);
        var listingId = new GeneratedId();
        listings.insert(listingId, sellerId, form);
        var auctionId = new GeneratedId();
        auctions.insert(auctionId, listingId.getId(), terms);
        return new Submitted(listingId.getId(), auctionId.getId(), AuctionStatus.PENDING);
    }

    public List<AuctionSnapshot> findOwn(long sellerId, AuctionSearch search) {
        return auctionViews.findBySeller(sellerId, search);
    }

    @Transactional
    public Resubmitted resubmit(long sellerId, long listingId, ListingForm form) {
        var ownership = listings.findOwnership(listingId);
        if (ownership == null) {
            throw missingListing();
        }
        if (ownership.sellerId() != sellerId) {
            throw new SessionAccessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "只能修改自己的房源");
        }

        var auction = auctions.lockById(ownership.auctionId());
        if (auction == null) {
            throw missingListing();
        }
        if (auction.status() != AuctionStatus.REJECTED) {
            throw ApiException.conflict("LISTING_NOT_EDITABLE", "只有已驳回的房源可以修改");
        }
        AuctionTerms terms = validatedTerms(form);
        listings.update(listingId, form);
        auctions.resubmit(auction.id(), terms);
        return new Resubmitted(listingId, auction.id(), AuctionStatus.PENDING, null);
    }

    private AuctionTerms validatedTerms(ListingForm form) {
        var start = AuctionTime.parse(form.startAt(), "startAt");
        var end = AuctionTime.parse(form.endAt(), "endAt");
        if (!start.isAfter(clock.now())) {
            throw ApiException.invalid("startAt", "开始时间必须晚于当前时间");
        }
        if (!end.isAfter(start)) {
            throw ApiException.invalid("endAt", "截止时间必须晚于开始时间");
        }
        return new AuctionTerms(form.startPrice(), form.step(), start, end);
    }

    private static ApiException missingListing() {
        return ApiException.notFound("LISTING_NOT_FOUND", "房源不存在");
    }

    public record Submitted(long listingId, long auctionId, AuctionStatus status) {
    }

    public record Resubmitted(long listingId, long auctionId, AuctionStatus status, String rejectReason) {
    }
}
