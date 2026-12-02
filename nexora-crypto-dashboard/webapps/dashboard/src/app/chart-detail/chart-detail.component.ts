import { Component, OnInit, AfterViewInit, ElementRef, ViewChild } from '@angular/core';
import { ActivatedRoute, Router } from '@angular/router';
import { createChart, IChartApi, LineStyle, Time } from 'lightweight-charts';
import { InfosCoin } from '../_models/account';
import { HeaderComponent } from '../_commons/header/header.component';
import { FooterComponent } from '../_commons/footer/footer.component';
import { FormsModule } from '@angular/forms';
import { CoinService } from '../_services/coin.service';
import { AuthService } from '../_services/AuthService';
import { TransactionService, TransactionRequest } from '../_services/transaction.service';

@Component({
  selector: 'app-crypto-detail',
  templateUrl: './chart-detail.component.html',
  styleUrls: ['./chart-detail.component.css'],
  standalone: true,
  imports: [HeaderComponent, FooterComponent, FormsModule]
})
export class ChartDetailComponent implements OnInit, AfterViewInit {
  @ViewChild('chartContainer', { static: true }) chartContainer!: ElementRef;
  chart!: IChartApi;
  cryptoId: string = '';
  selectedCoin: InfosCoin | null = null;
  mode: 'buy' | 'sell' = 'buy';
  amountInput: number = 0;
  resultAmount: number = 0;
  errorMessage: string = '';

  constructor(
    private transactionService: TransactionService,
    private router: Router,
    private route: ActivatedRoute,
    private coinService: CoinService,
    private authService: AuthService) { }
  ngAfterViewInit(): void {
    throw new Error('Method not implemented.');
  }

  ngOnInit(): void {
    this.cryptoId = this.route.snapshot.paramMap.get('id') || '';

    this.coinService.getAllCoinDetails().subscribe({
      next: (data) => {
        const coin = data.find(c => c.cryptoName.toLowerCase() === this.cryptoId.toLowerCase());
        if (coin) {
          this.selectedCoin = coin;
          this.initChartWithPrice(coin.currentPrice);
        } else {
          console.error('Crypto introuvable');
        }
      },
      error: (err) => console.error('Erreur lors du chargement de la crypto', err)
    });
  }

  initChartWithPrice(basePrice: number): void {
    this.chart = createChart(this.chartContainer.nativeElement, {
      width: this.chartContainer.nativeElement.offsetWidth,
      height: 330,
      layout: {
        background: { color: '#0e0e0e' },
        textColor: '#c9d1d9'
      },
      grid: {
        vertLines: { color: 'hsla(250, 47%, 53%, 1.00)' },
        horzLines: { color: 'rgba(250, 47%, 53%, 1.00)' }
      },
      timeScale: {
        borderColor: 'rgb(49, 25, 172)',
        timeVisible: true
      },
      rightPriceScale: {
        borderColor: 'rgb(49, 25, 172)',
        autoScale: true
      },
      crosshair: {
        mode: 1
      }
    });

    const now = Math.floor(Date.now() / 1000);
    const data = Array.from({ length: 48 }, (_, i) => ({
      time: (now - (48 - i) * 1800) as Time,
      value: Number((basePrice + (Math.random() - 0.5) * 1000).toFixed(2))
    }));

    const areaSeries = this.chart.addAreaSeries({
      topColor: 'rgba(252, 213, 53, 0.4)',
      bottomColor: 'rgba(252, 213, 53, 0)',
      lineColor: 'rgba(252, 213, 53, 1)',
      lineWidth: 2,
      priceFormat: {
        type: 'custom',
        formatter: (price: number) => price.toFixed(2) + ' €'
      },
      crosshairMarkerVisible: false
    });

    areaSeries.setData(data);
  }

  onCoinSelected(coin: InfosCoin): void {
    this.selectedCoin = coin;
    this.calculateConversion();
  }

  calculateConversion(): void {
    if (this.selectedCoin && this.amountInput > 0) {
      const price = this.selectedCoin.currentPrice;
      this.resultAmount =
        this.mode === 'buy'
          ? this.amountInput / price
          : this.amountInput * price;
    } else {
      this.resultAmount = 0;
    }
  }

  submit(): void {
    console.log('click buy');
    if (!this.selectedCoin) {
      this.errorMessage = 'Veuillez sélectionner une cryptomonnaie.';
      return;
    }

    // const userId = this.tokenStorage.getUserIdFromToken();
    const userId = this.authService.currentUser()?.id;
    // console.log(userId);
    if (userId != null) {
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
            this.errorMessage = '';
            this.router.navigate(['/home-auth']);
          },
          error: (err) => {
            console.error(`Erreur lors de la transaction :`, err);
            this.errorMessage = err.error?.message || 'Erreur inconnue';
          }
        });
      }
    }
  }
}
