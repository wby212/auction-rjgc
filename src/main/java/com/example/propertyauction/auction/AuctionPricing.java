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

    /** FR-24：单次加价最多 10 个步长。 */
    public static final int MAX_STEPS_PER_BID = 10;

    /** 最高可报价 = 最低可报价 + 9 个步长（有人出价时即当前价 + 10 个步长；首笔时即起拍价起共 10 档）。 */
    public static BigInteger maximumNextPrice(long startPrice, long step, Long currentPrice) {
        BigInteger minimum = minimumNextPrice(startPrice, step, currentPrice);
        BigInteger extra = BigInteger.valueOf(step).multiply(BigInteger.valueOf(MAX_STEPS_PER_BID - 1));
        return minimum.add(extra);
    }
}
