package com.nexora.nexora_crypto_api.controller;

import com.nexora.nexora_crypto_api.model.dto.TransactionDto;
import com.nexora.nexora_crypto_api.mappers.TransactionMapper;
import com.nexora.nexora_crypto_api.model.Transaction;
import com.nexora.nexora_crypto_api.model.User;
import com.nexora.nexora_crypto_api.response.ApiResponse;
import com.nexora.nexora_crypto_api.service.TransactionService;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.function.Consumer;

@RestController
@RequestMapping(value = "/api/transaction")
public class TransactionController {

    @Autowired
    private TransactionService transactionService;

    private static final Logger logger = LoggerFactory.getLogger(TransactionController.class);

    /**
     * Achat ou vente d'une cryptomonnaie, selon le champ "type" du corps : "BUY" ou "SELL".
     * L'utilisateur est toujours celui du JWT, jamais celui envoyé par le client.
     */
    @PostMapping
    public ResponseEntity<ApiResponse> executeTransaction(@Valid @RequestBody TransactionDto request, @AuthenticationPrincipal User currentUser) {
        request.setUserId(currentUser.getId());
        String type = request.getType() == null ? "" : request.getType().trim().toUpperCase();
        request.setType(type);

        Consumer<TransactionDto> action;
        String successMessage;
        switch (type) {
            case "BUY" -> {
                action = transactionService::buyCrypto;
                successMessage = "Successful purchase !";
            }
            case "SELL" -> {
                action = transactionService::sellCrypto;
                successMessage = "Successful sale !";
            }
            default -> {
                return ResponseEntity.badRequest().body(new ApiResponse("Type de transaction invalide"));
            }
        }

        try {
            action.accept(request);
            logger.info("{} crypto successful: {}", type, request.getCryptoName());
            return ResponseEntity.ok(new ApiResponse(successMessage));
        } catch (RuntimeException e) {
            logger.warn("{} crypto failed: {}, errorMessage: {}", type, request.getCryptoName(), e.getMessage());
            return ResponseEntity.badRequest().body(new ApiResponse(e.getMessage()));
        }
    }

    @GetMapping("/{userId}")
    public ResponseEntity<List<TransactionDto>> getAllTransacations(@PathVariable long userId, @AuthenticationPrincipal User currentUser) {
        if (currentUser.getId() != userId) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        List<Transaction> transactionList = transactionService.getAllTransactionsById(userId);
        List<TransactionDto> dtoList = TransactionMapper.dtoList(transactionList);
        return ResponseEntity.ok(dtoList);
    }
}
