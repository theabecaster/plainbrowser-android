const reading = globalThis.plainReading;
while (reading && reading.time === time && !reading.moved && innerWidth === reading.width && performance.now() - time < wait) {
  await new Promise((done) => requestAnimationFrame(done));
}
if (!reading || reading.time !== time) return false;
if (innerWidth === reading.width) reading.stop();
return innerWidth !== reading.width;