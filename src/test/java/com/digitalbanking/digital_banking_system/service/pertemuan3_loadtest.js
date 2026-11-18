import http from 'k6/http';
import { sleep, check } from 'k6';
import { htmlReport } from "https://raw.githubusercontent.com/benc-uk/k6-reporter/main/dist/bundle.js";
import { textSummary } from "https://jslib.k6.io/k6-summary/0.0.1/index.js";

// =====================================================================
// PENGUJIAN BEBAN BERTAHAP (1 - 1000 CLIENTS) - PERTEMUAN 3
// =====================================================================
export const options = {
  stages: [
    { duration: '15s', target: 50 },    // Ramp-up ke 50 VU
    { duration: '30s', target: 200 },   // Ramp-up ke 200 VU
    { duration: '30s', target: 500 },   // Ramp-up ke 500 VU
    { duration: '45s', target: 1000 },  // Puncak beban 1000 VU
    { duration: '20s', target: 0 },     // Ramp-down pemulihan ke 0 VU
  ],
  thresholds: {
    http_req_duration: ['p(95)<2000'], // 95% request harus di bawah 2 detik
    http_req_failed: ['rate<0.05'],     // Error rate harus di bawah 5%
  },
};

const BASE_URL = 'http://localhost:8080';

// Setup: Mendapatkan JWT Token dan Nomor Rekening User
export function setup() {
  const loginUrl = `${BASE_URL}/api/v1/auth/login`;
  
  const payload = JSON.stringify({
    email: 'handymuhammad255@gmail.com',
    password: 'muhammadZQR4TTTT@',
  });

  const params = {
    headers: { 'Content-Type': 'application/json' },
  };

  const res = http.post(loginUrl, payload, params);
  const jsonRes = res.json();
  const token = jsonRes && jsonRes.data ? jsonRes.data.accessToken : null;

  let accountNumber = '1001405980852951';

  // Ambil nomor rekening dari dashboard accounts
  if (token) {
    const accRes = http.get(`${BASE_URL}/api/v1/accounts`, {
      headers: {
        'Authorization': `Bearer ${token}`,
        'Content-Type': 'application/json',
      },
    });
    const accJson = accRes.json();
    if (accJson && accJson.data && accJson.data.length > 0) {
      accountNumber = accJson.data[0].accountNumber;
    }
  }

  return { token: token, accountNumber: accountNumber };
}

// User Flow: Dashboard -> Deposit -> Withdraw -> Transfer
export default function (data) {
  const authHeaders = {
    headers: {
      'Authorization': `Bearer ${data.token}`,
      'Content-Type': 'application/json',
    },
  };

  // 1. FITUR 1: AKSES DASHBOARD (GET /api/v1/accounts)
  const resDashboard = http.get(`${BASE_URL}/api/v1/accounts`, authHeaders);
  check(resDashboard, {
    'Dashboard status is 200': (r) => r.status === 200,
  });
  sleep(0.5);

  // 2. FITUR 2: DEPOSIT (POST /api/v1/transactions/deposit)
  const depositPayload = JSON.stringify({
    accountNumber: data.accountNumber,
    amount: 100.0,
    description: 'K6 Automated Load Test Deposit',
  });
  const resDeposit = http.post(`${BASE_URL}/api/v1/transactions/deposit`, depositPayload, authHeaders);
  check(resDeposit, {
    'Deposit status is 201': (r) => r.status === 201 || r.status === 200,
  });
  sleep(0.5);

  // 3. FITUR 3: WITHDRAW (POST /api/v1/transactions/withdraw)
  const withdrawPayload = JSON.stringify({
    accountNumber: data.accountNumber,
    amount: 25.0,
    description: 'K6 Automated Load Test Withdrawal',
  });
  const resWithdraw = http.post(`${BASE_URL}/api/v1/transactions/withdraw`, withdrawPayload, authHeaders);
  check(resWithdraw, {
    'Withdrawal status is 201': (r) => r.status === 201 || r.status === 200,
  });
  sleep(0.5);

  // 4. FITUR 4: TRANSFER (POST /api/v1/transactions/transfer)
  const transferPayload = JSON.stringify({
    fromAccountNumber: data.accountNumber,
    toAccountNumber: data.accountNumber, // Self account test
    amount: 10.0,
    description: 'K6 Automated Load Test Transfer',
  });
  const resTransfer = http.post(`${BASE_URL}/api/v1/transactions/transfer`, transferPayload, authHeaders);
  check(resTransfer, {
    'Transfer request accepted': (r) => r.status === 201 || r.status === 200 || r.status === 400,
  });
  sleep(0.5);
}

export function handleSummary(data) {
  return {
    "pertemuan3_report.html": htmlReport(data),
    stdout: textSummary(data, { indent: " ", enableColors: true }),
  };
}
