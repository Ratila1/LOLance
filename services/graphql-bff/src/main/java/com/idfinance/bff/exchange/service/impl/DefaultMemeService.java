package com.idfinance.bff.exchange.service.impl;

import com.idfinance.bff.meme.client.MemeClient;
import com.idfinance.bff.exchange.service.MemeService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class DefaultMemeService implements MemeService {
    private final MemeClient memeClient;
}
