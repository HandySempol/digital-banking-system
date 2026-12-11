import http from 'k6/http';
import { sleep, check } from 'k6';
import { Counter } from 'k6/metrics';

// =====================================================================
// PERTEMUAN 3: SCALABILITY & LOAD TESTING (5000 CLIENTS / 3 MINUTES)
// Target SLA (Ketentuan Umum): Response Time < 200ms, Error Rate < 1%
//
// Modes:
//   MODE=bench -> 45s scalability benchmark (compare 3 vs 5 instances)
//   MODE=5000  -> Full 3-minute ramp-up to 5000 VUs (default)
// =====================================================================

const MODE = __ENV.MODE || '5000';
const TAG = __ENV.TAG || MODE;
const BASE_URL = __ENV.BASE_URL || 'https://localhost';

export const options = {
  insecureSkipTLSVerify: true,
  discardResponseBodies: true,
  stages: MODE === 'bench'
    ? [
        { duration: '10s', target: 100 },
        { duration: '25s', target: 300 },
        { duration: '10s', target: 0 },
      ]
    : [
        { duration: '30s', target: 500 },
        { duration: '30s', target: 1500 },
        { duration: '40s', target: 3000 },
        { duration: '50s', target: 5000 },
        { duration: '30s', target: 0 },
      ],
  thresholds: {
    http_req_duration: ['p(95)<200'],
    http_req_failed: ['rate<0.01'],
  },
};

const shardHits = [
  new Counter('shard_1_hits'),
  new Counter('shard_2_hits'),
  new Counter('shard_3_hits'),
  new Counter('shard_4_hits'),
  new Counter('shard_5_hits'),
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

function recordHeaders(res) {
  const inst = headerVal(res, 'X-Instance-Name');
  const shard = headerVal(res, 'X-Database-Shard');

  if (inst === 'pc1-app1') appHits[0].add(1);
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
    'User-Agent': 'DigitalBanking-K6-Pertemuan3/1.0',
  };
  const emptyJar = new http.CookieJar();
  const users = [];
  const coveredShards = {};
  const password = 'K6Password123!';

  for (let i = 1; i <= 20; i++) {
    const email = `k6.shard.user${i}@bank.local`;
    const phone = `+628120000${String(i).padStart(4, '0')}`;

    let authRes = http.post(
      `${BASE_URL}/api/v1/auth/login`,
      JSON.stringify({ email, password }),
      { headers: jsonHeaders, jar: emptyJar, responseType: 'text' }
    );

    if (authRes.status !== 200) {
      authRes = http.post(
        `${BASE_URL}/api/v1/auth/register`,
        JSON.stringify({ email, password, firstName: 'K6User', lastName: `Num${i}`, phone }),
        { headers: jsonHeaders, jar: emptyJar, responseType: 'text' }
      );
    }

    if (authRes.status === 200 || authRes.status === 201) {
      const body = JSON.parse(authRes.body);
      const token = body && body.data ? body.data.accessToken : null;
      const userId = body && body.data && body.data.user ? body.data.user.id : null;

      if (token && userId !== null) {
        const authHdrs = {
          'Authorization': `Bearer ${token}`,
          'Content-Type': 'application/json',
          'User-Agent': 'DigitalBanking-K6-Pertemuan3/1.0',
        };
        const accRes = http.get(`${BASE_URL}/api/v1/accounts`, {
          headers: authHdrs,
          jar: emptyJar,
          responseType: 'text',
        });
        const accJson = JSON.parse(accRes.body);
        if (accJson && accJson.data && accJson.data.length > 0) {
          const accountNumber = accJson.data[0].accountNumber;
          const resolvedShard = `shard-${(userId % 5) + 1}`;
          coveredShards[resolvedShard] = true;
          users.push({ id: userId, email, token, accountNumber, shard: resolvedShard });
        }
      }
    }

    if (Object.keys(coveredShards).length === 5 && users.length >= 10) {
      break;
    }
  }

  console.log(`[SETUP] Prepared ${users.length} users across shards: ${Object.keys(coveredShards).sort().join(', ')}`);
  if (users.length === 0) {
    throw new Error('Setup failed: 0 users prepared.');
  }
  return { users };
}

export default function (data) {
  const idx = (__VU - 1) % data.users.length;
  const user = data.users[idx];

  const params = {
    headers: {
      'Authorization': `Bearer ${user.token}`,
      'Content-Type': 'application/json',
      'User-Agent': 'DigitalBanking-K6-Pertemuan3/1.0',
    },
    timeout: '10s',
  };

  // 1. Read path (CDN -> WAF -> LB -> App -> ProxySQL -> MySQL Replica)
  const resRead = http.get(`${BASE_URL}/api/v1/accounts`, params);
  recordHeaders(resRead);
  check(resRead, {
    'GET /accounts 200': (r) => r.status === 200,
  });

  // 2. Write path (CDN -> WAF -> LB -> App -> ProxySQL -> MySQL Primary)
  const resWrite = http.post(
    `${BASE_URL}/api/v1/transactions/deposit`,
    JSON.stringify({
      accountNumber: user.accountNumber,
      amount: 10.0,
      description: 'Pertemuan 3 Load Test',
    }),
    params
  );
  recordHeaders(resWrite);
  check(resWrite, {
    'POST /deposit 201': (r) => r.status === 201 || r.status === 200,
  });

  sleep(1);
}

export function handleSummary(data) {
  const summaryJsonPath = `pertemuan3_summary_${TAG}.json`;
  const reportHtmlPath = `pertemuan3_report_${TAG}.html`;
  const m = data.metrics || {};
  const reqs = m.http_reqs ? m.http_reqs.values.count : 0;
  const rps = m.http_reqs ? m.http_reqs.values.rate.toFixed(2) : '0.00';
  const dur = m.http_req_duration ? m.http_req_duration.values : {};
  const failRate = m.http_req_failed ? (m.http_req_failed.values.rate * 100).toFixed(2) : '0.00';

  const html = `<!DOCTYPE html>
<html lang="id"><head><meta charset="UTF-8"><title>K6 Report (${TAG})</title>
<style>body{font-family:Inter,system-ui,sans-serif;background:#f8fafc;color:#1e293b;padding:32px}
.box{max-width:860px;margin:auto;background:#fff;border-radius:12px;padding:24px;box-shadow:0 8px 24px rgba(0,0,0,.08)}
table{width:100%;border-collapse:collapse;margin-top:16px}th,td{padding:10px 12px;border-bottom:1px solid #e2e8f0;text-align:left}
th{background:#1e293b;color:#fff}</style></head>
<body><div class="box"><h2>K6 Load Test Report — ${TAG}</h2>
<p>Total Requests: <strong>${reqs}</strong> | Throughput: <strong>${rps} req/s</strong> | Error Rate: <strong>${failRate}%</strong></p>
<table><tr><th>Metric</th><th>Avg</th><th>Med</th><th>P(90)</th><th>P(95)</th><th>Max</th></tr>
<tr><td>http_req_duration (ms)</td><td>${(dur.avg||0).toFixed(2)}</td><td>${(dur.med||0).toFixed(2)}</td><td>${(dur['p(90)']||0).toFixed(2)}</td><td>${(dur['p(95)']||0).toFixed(2)}</td><td>${(dur.max||0).toFixed(2)}</td></tr>
</table></div></body></html>`;

  const text = [
    `\n=== K6 SUMMARY (${TAG}) ===`,
    `Total Requests : ${reqs} (${rps} req/s)`,
    `Error Rate     : ${failRate}%`,
    `Duration (ms)  : avg=${(dur.avg||0).toFixed(2)} med=${(dur.med||0).toFixed(2)} p(95)=${(dur['p(95)']||0).toFixed(2)} max=${(dur.max||0).toFixed(2)}\n`,
  ].join('\n');

  return {
    [summaryJsonPath]: JSON.stringify(data, null, 2),
    [reportHtmlPath]: html,
    stdout: text,
  };
}
