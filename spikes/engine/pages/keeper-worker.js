const word = '{{token}}';
addEventListener('message', (event) => event.ports[0].postMessage(word));
