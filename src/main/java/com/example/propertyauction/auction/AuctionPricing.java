package com.example.propertyauction.auction;

import java.math.BigInteger;

public final class AuctionPricing {
    private AuctionPricing() {
    }

    public static BigInteger minimumNextPrice(long startPrice, long step, Long currentPrice) {
        if (currentPrice == null) {
            return BigInteger.valueOf(startPrice);
        }
        return BigInteger.valueOf(currentPrice).add(BigInteger.valueOf(step));
    }
}
