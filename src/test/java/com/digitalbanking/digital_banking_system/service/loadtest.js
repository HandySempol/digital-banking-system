import http from 'k6/http';
import { sleep, check } from 'k6';
import { htmlReport } from "https://raw.githubusercontent.com/benc-uk/k6-reporter/main/dist/bundle.js";
import { textSummary } from "https://jslib.k6.io/k6-summary/0.0.1/index.js";

export const options = {
  stages: [
    { duration: '30s', target: 50 },   
    { duration: '1m', target: 500 },   
    { duration: '1m', target: 1000 },  
    { duration: '30s', target: 0 },    
  ],
};

export function setup() {
  const loginUrl = 'http://localhost:8080/api/v1/auth/login';
  
  const payload = JSON.stringify({
    email: 'handymuhammad255@gmail.com', //[cite: 1]
    password: 'muhammadZQR4TTTT@',
  });

  const params = {
    headers: { 'Content-Type': 'application/json' },
  };

  const res = http.post(loginUrl, payload, params);

  console.log(`[SETUP] Status Login: ${res.status}`);

  // Mengambil token dari path nested "data.accessToken" 🗝️✨
  const jsonRes = res.json();
  const token = jsonRes && jsonRes.data ? jsonRes.data.accessToken : null;
  
  console.log(`[SETUP] Token terambil: ${token}`);

  return { token: token };
}

export default function (data) {
  const params = {
    headers: {
      'Authorization': `Bearer ${data.token}`,
      'Content-Type': 'application/json',
    },
  };

  const res = http.get('http://localhost:8080/api/v1/accounts', params); 

  console.log(`[TEST] Status GET API: ${res.status}`);

  check(res, {
    'status is 200': (r) => r.status === 200,
  });

  sleep(1); 
}

export function handleSummary(data) {
  return {
    "report.html": htmlReport(data),
    stdout: textSummary(data, { indent: " ", enableColors: true }),
  };
}