const response = await fetch(url);
const blob = await response.blob();
const dataURL = await new Promise((resolve, reject) => {
  const reader = new FileReader();
  reader.onload = () => resolve(reader.result);
  reader.onerror = () => reject(reader.error);
  reader.readAsDataURL(blob);
});
return { type: blob.type, data: dataURL.slice(dataURL.indexOf(',') + 1) };