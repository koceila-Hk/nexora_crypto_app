import { Component } from '@angular/core';
import { HeaderComponent } from "../_commons/header/header.component";
import { FooterComponent } from "../_commons/footer/footer.component";
import { CommonModule } from '@angular/common';
import { CryptoDetailsComponent } from '../_commons/crypto-details/crypto-details.component';
import { FormsModule, ReactiveFormsModule } from '@angular/forms';
import { TransactionService, TransactionRequest } from '../_services/transaction.service';
import { Router } from '@angular/router';
// import { TokenStorageService } from '../_services/tokenStorageService';
import { InfosCoin } from '../_models/account';
import { AuthService } from '../_services/AuthService';

@Component({
  selector: 'app-markets',
  standalone: true,
  imports: [
    HeaderComponent,
    FooterComponent,
    CommonModule,
    CryptoDetailsComponent,
    ReactiveFormsModule,
    FormsModule
  ],
  templateUrl: './dashboard-buy-sell-coin.component.html',
  styleUrl: './dashboard-buy-sell-coin.component.css'
})

export class DashboardBuySellCoinComponent {
  selectedCoin?: InfosCoin;
  mode: 'buy' | 'sell' = 'buy';
  amountInput: number = 0;
  resultAmount: number = 0;
  errorMessage: string = '';
  infoMessage: string | undefined;

  constructor(private transactionService: TransactionService,
    private router: Router,
    // private tokenStorage: TokenStorageService,
    private authService: AuthService) { }

  onCoinSelected(coin: InfosCoin): void {
    this.selectedCoin = coin;
    this.calculateConversion();
  }

  calculateConversion(): void {
    if (this.selectedCoin && this.amountInput > 0) {
      const price = this.selectedCoin.currentPrice;
      if (this.mode === 'buy') {
        this.resultAmount = this.amountInput / price;
      } else {
        this.resultAmount = this.amountInput * price;
      }
      this.errorMessage = '';
    } else {
      this.resultAmount = 0;
    }
  }

  submit(): void {
    if (!this.selectedCoin) {
      this.errorMessage = 'Veuillez sélectionner une cryptomonnaie.';
      return;
    }

    // const userId = this.tokenStorage.getUserIdFromToken();
    const userId = this.authService.currentUser()?.id;
    // console.log(userId);
    if (!userId) {
      this.router.navigate(['/login']);
      return;
    }
    if (this.selectedCoin && this.amountInput > 0) {
      // BUY : l'utilisateur saisit un montant en euros, on envoie la quantité de crypto correspondante
      // SELL : l'utilisateur saisit directement la quantité à vendre
      const transaction: TransactionRequest = {
        cryptoName: this.selectedCoin.cryptoName,
        quantity: this.mode === 'buy' ? this.resultAmount : this.amountInput,
        type: this.mode === 'buy' ? 'BUY' : 'SELL'
      };

      this.transactionService.executeTransaction(transaction).subscribe({
        next: (res) => {
          this.infoMessage = 'Transaction effectuée avec succès';
          setTimeout(() => {
            this.router.navigate(['/home-auth']);
          }, 3000);
        },
        error: (err) => {
          console.error(`Erreur lors de la transaction :`, err);
          this.errorMessage = err.error?.message || 'Erreur inconnue';
        }
      });
    }

  }
}
