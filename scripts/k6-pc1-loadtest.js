import http from 'k6/http';
import { sleep, check } from 'k6';
import { Counter } from 'k6/metrics';
import { htmlReport } from "https://raw.githubusercontent.com/benc-uk/k6-reporter/main/dist/bundle.js";
import { textSummary } from "https://jslib.k6.io/k6-summary/0.0.1/index.js";

// =====================================================================
// PC 1 - K6 MULTI-SHARD HTTPS LOAD TEST (Up to 1000 Concurrent VUs)
// Flow: K6 -> https://localhost -> pc1-cdn -> pc1-waf -> pc1-lb
//       -> pc1-auth1..2 (Login) / pc1-app1..5 (Autoscaler)
//       -> pc1-proxysql (user_id mod 5 + R/W Split) -> Shard 1..5
//
// Usage:
//   Smoke test (quick check): k6 run -e MODE=smoke scripts/k6-pc1-loadtest.js
//   Full 1000 VU load test  : k6 run scripts/k6-pc1-loadtest.js
// =====================================================================

const MODE = __ENV.MODE || 'full';
const BASE_URL = __ENV.BASE_URL || 'https://localhost';

export const options = {
  insecureSkipTLSVerify: true,
  stages: MODE === 'smoke'
    ? [
        { duration: '5s', target: 10 },
        { duration: '10s', target: 25 },
        { duration: '5s', target: 0 },
      ]
    : [
        { duration: '15s', target: 50 },
        { duration: '30s', target: 250 },
        { duration: '30s', target: 500 },
        { duration: '45s', target: 1000 },
        { duration: '20s', target: 0 },
      ],
  thresholds: {
    http_req_duration: ['p(95)<3000'],
    http_req_failed: ['rate<0.05'],
  },
};

// Custom distribution counters for Bab V evaluation
const shardHits = [
  new Counter('shard_1_hits'),
  new Counter('shard_2_hits'),
  new Counter('shard_3_hits'),
  new Counter('shard_4_hits'),
  new Counter('shard_5_hits'),
];
const authHits = [
  new Counter('auth_pc1_auth1_hits'),
  new Counter('auth_pc1_auth2_hits'),
];
const appHits = [
  new Counter('app_pc1_app1_hits'),
  new Counter('app_pc1_app2_hits'),
  new Counter('app_pc1_app3_hits'),
  new Counter('app_pc1_app4_hits'),
  new Counter('app_pc1_app5_hits'),
];

function headerVal(res, name) {
  if (!res || !res.headers) return '';
  const target = name.toLowerCase();
  for (const key of Object.keys(res.headers)) {
    if (key.toLowerCase() === target) {
      return String(res.headers[key]).split(',')[0].trim();
    }
  }
  return '';
}

function recordInstanceAndShard(res) {
  const inst = headerVal(res, 'X-Instance-Name');
  const shard = headerVal(res, 'X-Database-Shard');

  if (inst === 'pc1-auth1') authHits[0].add(1);
  else if (inst === 'pc1-auth2') authHits[1].add(1);
  else if (inst === 'pc1-app1') appHits[0].add(1);
  else if (inst === 'pc1-app2') appHits[1].add(1);
  else if (inst === 'pc1-app3') appHits[2].add(1);
  else if (inst === 'pc1-app4') appHits[3].add(1);
  else if (inst === 'pc1-app5') appHits[4].add(1);

  if (shard === 'shard-1') shardHits[0].add(1);
  else if (shard === 'shard-2') shardHits[1].add(1);
  else if (shard === 'shard-3') shardHits[2].add(1);
  else if (shard === 'shard-4') shardHits[3].add(1);
  else if (shard === 'shard-5') shardHits[4].add(1);
}

export function setup() {
  const jsonHeaders = {
    'Content-Type': 'application/json',
    'User-Agent': 'DigitalBanking-K6-LoadTest/1.0',
  };

  const users = [];
  const coveredShards = {};
  const password = 'K6Password123!';

  // Register or login up to 20 test users until all 5 shards (user_id mod 5 = 0..4) are represented
  const emptyJar = new http.CookieJar();
  for (let i = 1; i <= 20; i++) {
    const email = `k6.shard.user${i}@bank.local`;
    const phone = `+628120000${String(i).padStart(4, '0')}`;

    let authRes = http.post(
      `${BASE_URL}/api/v1/auth/register`,
      JSON.stringify({
        email,
        password,
        firstName: 'K6User',
        lastName: `Num${i}`,
        phone,
      }),
      { headers: jsonHeaders, jar: emptyJar }
    );

    if (authRes.status === 409 || authRes.status === 400) {
      authRes = http.post(
        `${BASE_URL}/api/v1/auth/login`,
        JSON.stringify({ email, password }),
        { headers: jsonHeaders, jar: emptyJar }
      );
    }

    recordInstanceAndShard(authRes);

    if (authRes.status === 200 || authRes.status === 201) {
      const body = authRes.json();
      const token = body && body.data ? body.data.accessToken : null;
      const userId = body && body.data && body.data.user ? body.data.user.id : null;
      const shardHeader = headerVal(authRes, 'X-Database-Shard');

      if (token && userId !== null) {
        const authHdrs = {
          'Authorization': `Bearer ${token}`,
          'Content-Type': 'application/json',
          'User-Agent': 'DigitalBanking-K6-LoadTest/1.0',
        };

        const accRes = http.get(`${BASE_URL}/api/v1/accounts`, { headers: authHdrs, jar: emptyJar });
        const accJson = accRes.json();
        if (accJson && accJson.data && accJson.data.length > 0) {
          const accountNumber = accJson.data[0].accountNumber;

          // Seed sufficient balance so withdraw & cross-shard transfers always succeed
          http.post(
            `${BASE_URL}/api/v1/transactions/deposit`,
            JSON.stringify({
              accountNumber,
              amount: 1000000.0,
              description: 'K6 Initial Seed Balance',
            }),
            { headers: authHdrs, jar: emptyJar }
          );

          const shardIdx = userId % 5;
          const resolvedShard = `shard-${shardIdx + 1}`;
          coveredShards[resolvedShard] = true;
          users.push({
            id: userId,
            email,
            token,
            accountNumber,
            shard: resolvedShard,
          });
        }
      }
    }

    if (Object.keys(coveredShards).length === 5 && users.length >= 10) {
      break;
    }
  }

  console.log(`[SETUP] Prepared ${users.length} users across shards: ${Object.keys(coveredShards).sort().join(', ')}`);
  if (users.length === 0) {
    throw new Error('Setup failed: 0 users prepared. Ensure pc1-auth1..2 and pc1-app1..3 are healthy.');
  }
  return { users };
}

export default function (data) {
  if (!data.users || data.users.length === 0) {
    return;
  }

  const idx = (__VU - 1) % data.users.length;
  const user = data.users[idx];
  const receiver = data.users[(idx + 1) % data.users.length];

  const params = {
    headers: {
      'Authorization': `Bearer ${user.token}`,
      'Content-Type': 'application/json',
      'User-Agent': 'DigitalBanking-K6-LoadTest/1.0',
    },
  };

  // 1. READ (ProxySQL -> Replica): Fetch accounts
  const resAccounts = http.get(`${BASE_URL}/api/v1/accounts`, params);
  recordInstanceAndShard(resAccounts);
  check(resAccounts, {
    'GET /accounts 200': (r) => r.status === 200,
    'Routed to App Server': (r) => headerVal(r, 'X-Instance-Name').startsWith('pc1-app'),
    'Matched user shard': (r) => headerVal(r, 'X-Database-Shard') === user.shard,
  });
  sleep(0.3);

  // 2. WRITE (ProxySQL -> Primary): Deposit
  const resDeposit = http.post(
    `${BASE_URL}/api/v1/transactions/deposit`,
    JSON.stringify({
      accountNumber: user.accountNumber,
      amount: 100.0,
      description: 'K6 Load Test Deposit',
    }),
    params
  );
  recordInstanceAndShard(resDeposit);
  check(resDeposit, {
    'POST /deposit 201': (r) => r.status === 201 || r.status === 200,
  });
  sleep(0.3);

  // 3. WRITE (ProxySQL -> Primary): Withdraw
  const resWithdraw = http.post(
    `${BASE_URL}/api/v1/transactions/withdraw`,
    JSON.stringify({
      accountNumber: user.accountNumber,
      amount: 25.0,
      description: 'K6 Load Test Withdraw',
    }),
    params
  );
  recordInstanceAndShard(resWithdraw);
  check(resWithdraw, {
    'POST /withdraw 201': (r) => r.status === 201 || r.status === 200,
  });
  sleep(0.3);

  // 4. CROSS-SHARD / SAME-SHARD TRANSFER (ProxySQL -> Primary)
  if (receiver && receiver.accountNumber !== user.accountNumber) {
    const resTransfer = http.post(
      `${BASE_URL}/api/v1/transactions/transfer`,
      JSON.stringify({
        fromAccountNumber: user.accountNumber,
        toAccountNumber: receiver.accountNumber,
        amount: 10.0,
        description: 'K6 Load Test Transfer',
      }),
      params
    );
    recordInstanceAndShard(resTransfer);
    check(resTransfer, {
      'POST /transfer 201': (r) => r.status === 201 || r.status === 200,
    });
    sleep(0.3);
  }

  // 5. READ (ProxySQL -> Replica): Paginated transaction history
  const resHistory = http.get(`${BASE_URL}/api/v1/transactions/paginated?page=0&size=5`, params);
  recordInstanceAndShard(resHistory);
  check(resHistory, {
    'GET /transactions/paginated 200': (r) => r.status === 200,
  });

  // Periodic Auth server check (every 30th iteration per VU so BCrypt on 0.5 vCPU auth nodes stays healthy)
  if (__ITER % 30 === 0) {
    const resLogin = http.post(
      `${BASE_URL}/api/v1/auth/login`,
      JSON.stringify({ email: user.email, password: 'K6Password123!' }),
      {
        headers: { 'Content-Type': 'application/json', 'User-Agent': 'DigitalBanking-K6-LoadTest/1.0' },
        timeout: '10s',
      }
    );
    recordInstanceAndShard(resLogin);
    check(resLogin, {
      'POST /auth/login 200': (r) => r.status === 200,
      'Routed to Auth Server': (r) => headerVal(r, 'X-Instance-Name').startsWith('pc1-auth'),
    });
  }

  sleep(0.5);
}

export function handleSummary(data) {
  return {
    "pc1_loadtest_report.html": htmlReport(data),
    stdout: textSummary(data, { indent: " ", enableColors: true }),
  };
}
