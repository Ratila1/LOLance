package com.idfinance.bff.market_data.service;

import com.idfinance.bff.exchange.dto.auth.AuthContext;
import com.idfinance.bff.market_data.dto.movers.MoversDto;

public interface MoversService {
    MoversDto getTopMovers(AuthContext auth, String window, String by, int limit, int offset);
}
