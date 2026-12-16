package com.example.propertyauction.listing.web;

import com.example.propertyauction.auction.AuctionStatus;
import com.example.propertyauction.auction.AuctionSearch;
import com.example.propertyauction.auction.AuctionTime;
import com.example.propertyauction.auction.persistence.AuctionSnapshot;
import com.example.propertyauction.common.web.RequestIds;
import com.example.propertyauction.listing.service.ReviewService;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/reviews")
public class ReviewController {
    private final ReviewService reviews;

    public ReviewController(ReviewService reviews) {
        this.reviews = reviews;
    }

    @GetMapping("/pending")
    public List<PendingListing> findPending(@RequestParam Map<String, String> filters) {
        return reviews.findPending(AuctionSearch.from(filters)).stream().map(PendingListing::from).toList();
    }

    @PostMapping("/{auctionId}")
    public ReviewService.Decision decide(@PathVariable("auctionId") long auctionId, @RequestBody @Valid ReviewForm form) {
        return reviews.decide(RequestIds.requirePositive(auctionId, "auctionId"), form);
    }

    @PostMapping("/{auctionId}/unpublish")
    public ReviewService.Decision unpublish(@PathVariable("auctionId") long auctionId) {
        return reviews.unpublish(RequestIds.requirePositive(auctionId, "auctionId"));
    }

    public record PendingListing(long listingId, long auctionId, long sellerId, String sellerName, AuctionStatus status,
                                 String title, String address, String community, BigDecimal area, String layout,
                                 String imageUrl, long startPrice, long step, String startAt, String endAt) {
        static PendingListing from(AuctionSnapshot row) {
            return new PendingListing(row.listingId(), row.auctionId(), row.sellerId(), row.sellerName(), row.status(),
                    row.title(), row.address(), row.community(), row.area(), row.layout(), row.imageUrl(),
                    row.startPrice(), row.step(), AuctionTime.format(row.startAt()), AuctionTime.format(row.endAt()));
        }
    }
}
