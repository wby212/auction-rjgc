package com.example.propertyauction.listing.web;

import static com.example.propertyauction.auth.session.SessionRoleConfiguration.USER_ID_ATTRIBUTE;

import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.AuctionSearch;
import com.example.propertyauction.auction.AuctionTime;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.common.web.RequestIds;
import com.example.propertyauction.listing.service.ListingService;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/seller/listings")
public class SellerListingController {
    private final ListingService listings;

    public SellerListingController(ListingService listings) {
        this.listings = listings;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ListingService.Submitted submit(@RequestAttribute(USER_ID_ATTRIBUTE) long sellerId,
                                           @RequestBody @Valid ListingForm form) {
        return listings.submit(sellerId, form);
    }

    @GetMapping
    public List<SellerListing> findOwn(@RequestAttribute(USER_ID_ATTRIBUTE) long sellerId,
                                       @RequestParam Map<String, String> filters) {
        return listings.findOwn(sellerId, AuctionSearch.from(filters)).stream().map(SellerListing::from).toList();
    }

    @PutMapping("/{listingId}")
    public ListingService.Resubmitted resubmit(@RequestAttribute(USER_ID_ATTRIBUTE) long sellerId,
                                              @PathVariable("listingId") long listingId,
                                              @RequestBody @Valid ListingForm form) {
        return listings.resubmit(sellerId, RequestIds.requirePositive(listingId, "listingId"), form);
    }

    public record SellerListing(long listingId, long auctionId, String title, String address, String community, BigDecimal area,
                                String layout, String imageUrl, long startPrice, long step, String startAt,
                                String endAt, AuctionStatus status, AuctionStatus.Phase phase, String rejectReason,
                                Long currentPrice, AuctionSnapshot.Leader leader, AuctionSnapshot.Result result) {
        static SellerListing from(AuctionSnapshot row) {
            return new SellerListing(row.listingId(), row.auctionId(), row.title(), row.address(), row.community(), row.area(),
                    row.layout(), row.imageUrl(), row.startPrice(), row.step(), AuctionTime.format(row.startAt()),
                    AuctionTime.format(row.endAt()), row.status(), row.phase(), row.rejectReason(),
                    row.currentPrice(), row.leader(), row.result());
        }
    }
}
