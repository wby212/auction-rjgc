package com.example.propertyauction.auction.web;

import com.example.propertyauction.auction.AuctionTime;
import com.example.propertyauction.auction.push.AuctionEventHub;
import com.example.propertyauction.auction.service.AuctionQueryService;
import com.example.propertyauction.auth.session.SessionAccessException;
import com.example.propertyauction.common.web.RequestIds;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * GET /api/auctions/{auctionId}/events：订阅场次实时事件（text/event-stream）。
 * 权限与场次详情相同：登录后任意角色可订阅，未上架或不存在的场次返回 404。
 * 事件：ready（连接建立）、bid（新的领先出价）、closed（落槌）、withdrawn（撤销发布）。
 * 连接属于发起订阅的登录会话：退出登录或会话超时后，服务端关闭该会话的全部连接，不再推送。
 */
@RestController
@RequestMapping("/api/auctions")
public class AuctionEventController {
    private final AuctionQueryService auctions;
    private final AuctionEventHub hub;

    public AuctionEventController(AuctionQueryService auctions, AuctionEventHub hub) {
        this.auctions = auctions;
        this.hub = hub;
    }

    @GetMapping(path = "/{auctionId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter events(@PathVariable("auctionId") long auctionId, HttpServletRequest request) {
        var detail = auctions.detail(RequestIds.requirePositive(auctionId, "auctionId"));
        // 拦截器已经校验过登录；这里再取一次会话，是因为它可能恰好在这期间失效（退出登录、超时）
        HttpSession session = request.getSession(false);
        Optional<SseEmitter> emitter = session == null ? Optional.empty()
                : hub.subscribe(detail.auctionId(), session, AuctionTime.format(detail.serverTime()));
        return emitter.orElseThrow(
                () -> new SessionAccessException(HttpStatus.UNAUTHORIZED, "UNAUTHENTICATED", "请先登录"));
    }
}
