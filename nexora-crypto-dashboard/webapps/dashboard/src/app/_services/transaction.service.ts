import { HttpClient } from '@angular/common/http';
import { Observable } from 'rxjs';
import { AccountInfosTransaction } from '../_models/account';
import { Injectable } from '@angular/core';
import { environment } from '../../environments/envionment';


@Injectable({
  providedIn: 'root'
})
export class TransactionService {
  private baseUrl = environment.apiUrl + '/transaction';

  constructor(private http: HttpClient) {}

  getTransactionsByUserId(userId: number): Observable<AccountInfosTransaction[]> {
    return this.http.get<AccountInfosTransaction[]>(`${this.baseUrl}/${userId}`, { withCredentials: true });
  }

  // Achat ou vente : le backend choisit l'opération selon transaction.type ('BUY' | 'SELL')
  executeTransaction(transaction: TransactionRequest): Observable<{ message: string }> {
    return this.http.post<{ message: string }>(this.baseUrl, transaction, { withCredentials: true });
  }
}

export interface TransactionRequest {
  cryptoName: string;
  quantity: number;
  type: 'BUY' | 'SELL';
  unitPrice?: number;
  totalAmount?: number;
}