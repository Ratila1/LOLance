package com.idfinance.bff.market_data.controller;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.movers.MoversDto;
import com.idfinance.bff.market_data.service.MoversService;
import lombok.RequiredArgsConstructor;
import org.springframework.graphql.data.method.annotation.Argument;
import org.springframework.graphql.data.method.annotation.ContextValue;
import org.springframework.graphql.data.method.annotation.QueryMapping;
import org.springframework.stereotype.Controller;

import static com.idfinance.bff.core.util.AuthUtil.safeAuth;

@Controller
@RequiredArgsConstructor
public class MoversController {

    private final MoversService moversService;

    @QueryMapping
    public MoversDto marketTopMovers(
            @ContextValue(name = "authContext", required = false) AuthContext auth,
            @Argument String window,
            @Argument String by,
            @Argument int limit,
            @Argument int offset
    ) {
        return moversService.getTopMovers(safeAuth(auth), window, by, limit, offset);
    }
}
