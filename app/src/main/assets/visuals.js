const RetroVisuals = (() => {
  const modes = [
    {id:"bars", name:"Спектр Winamp", bandwidth:"wide"},
    {id:"fire", name:"Огненный спектр", bandwidth:"wide", coloring:"fire"},
    {id:"thin", name:"Узкие полосы", bandwidth:"thin"},
    {id:"line", name:"Осциллограф · линия", oscStyle:"lines"},
    {id:"dots", name:"Осциллограф · точки", oscStyle:"dots"},
    {id:"solid", name:"Осциллограф · заливка", oscStyle:"solid"},
    {id:"flower", name:"Звуковой цветок", renderer:WaveVisualizers.Flower, options:{count:28,lineColor:"#efb7fa",fillColor:"#ab66bc99"}},
    {id:"glob", name:"Жидкий контур", renderer:WaveVisualizers.Glob, options:{count:32,lineWidth:2,lineColor:"#99f3c9",fillColor:"#477e6c88"}},
    {id:"shine", name:"Лучевой спектр", renderer:WaveVisualizers.Shine, options:{count:30,lineWidth:2,lineColor:"#ffbc76",rounded:true,offset:true}},
    {id:"rings", name:"Звуковые кольца", renderer:WaveVisualizers.Circles, options:{count:22,lineWidth:1.5,lineColor:"#a69aecbb"}},
    {id:"turntable", name:"Радиальный эквалайзер", renderer:WaveVisualizers.Turntable, options:{count:26,lineColor:"#14111f",fillColor:"#72d4cf"}},
    {id:"cubes", name:"Зеркальные блоки", renderer:WaveVisualizers.Cubes, options:{count:24,center:true,mirroredY:true,lineColor:"#14111f",fillColor:"#d5a4f0"}},
    {id:"wmp-swirl", name:"Ambience · Swirl", preset:17},
    {id:"wmp-water", name:"Ambience · Water", preset:20},
    {id:"wmp-bubble", name:"Ambience · Bubble", preset:21},
    {id:"none", name:"Без эффектов"}
  ];
  const colors = [
    "#100f1b","#292438","#f16b64","#f77f54","#fa984e","#ffc35f","#e6d268","#bfdf77",
    "#9fe48b","#85e7a1","#7fe8b8","#78e1cb","#72d4cf","#70c5cb","#6ab4c3","#63a3b6",
    "#5a92a8","#527e95","#bdf9de","#a1f1d0","#88ddbb","#72c6aa","#60ab97","#ffdfac"
  ];
  const samples = new Uint8Array(1024);
  const waveform = new Float32Array(samples.length);
  const magnitudes = new Float32Array(samples.length / 2);
  const frequencies = new Uint8Array(magnitudes.length);
  const ambienceFrequencies = new Uint8Array(1024);
  const fft = new WebampClassic.FFT();
  const painters = new WeakMap();
  const analyser = {
    fftSize: samples.length,
    frequencyBinCount: samples.length / 2,
    getByteTimeDomainData(buffer) { buffer.set(samples.subarray(0, buffer.length)); }
  };

  function updateFrequencies(pcm) {
    if (!pcm) {
      frequencies.fill(0);
      return;
    }
    for (let i=0; i<samples.length; i++) waveform[i] = (samples[i]-128) / 128;
    fft.timeToFrequencyDomain(waveform,magnitudes);
    for (let i=0; i<frequencies.length; i++) {
      const db = 20 * Math.log10(magnitudes[i] * (4 / samples.length));
      frequencies[i] = Math.max(0, Math.min(255, (db+78) * (255/56)));
    }
  }

  function waveFrame(canvas, mode, pcm) {
    const width = canvas.clientWidth;
    const height = canvas.clientHeight;
    if (width < 96 || height < 12) return;
    const scale = Math.min(window.devicePixelRatio || 1, 1.5, 900 / width, 460 / height);
    const w = Math.round(width * scale);
    const h = Math.round(height * scale);
    let active = painters.get(canvas);
    if (active?.id !== mode.id || canvas.width !== w || canvas.height !== h) {
      canvas.width = w;
      canvas.height = h;
      const context = canvas.getContext("2d");
      const painter = new mode.renderer({
        frequencyBand:"base", diameter:Math.min(w,h) / 3,
        cubeHeight:Math.max(4, Math.round(h / 24)), gap:3, ...mode.options
      });
      active = {id:mode.id, painter, context};
      painters.set(canvas, active);
    }
    updateFrequencies(pcm);
    active.context.clearRect(0,0,w,h);
    active.painter.draw(frequencies,active.context);
  }

  function ambienceFrame(canvas, mode, pcm) {
    let active = painters.get(canvas);
    if (active?.id!==mode.id) {
      canvas.width = 256;
      canvas.height = 192;
      const context = canvas.getContext("2d");
      const painter = new WmpAmbience({preset:mode.preset, channels:1});
      const image = context.createImageData(canvas.width,canvas.height);
      active = {id:mode.id, context, painter, image, pixels:new Uint32Array(image.data.buffer)};
      painters.set(canvas,active);
    }
    updateFrequencies(pcm);
    ambienceFrequencies.set(frequencies);
    const surface = active.painter.render({
      freq:[ambienceFrequencies,ambienceFrequencies], wave:[samples,samples],
      state:pcm ? 2 : 0, timeStamp:0
    });
    for (let i=0; i<surface.px.length; i++) active.pixels[i] = surface.px[i] | 0xff000000;
    active.context.putImageData(active.image,0,0);
  }

  function frame(canvas, pcm) {
    if (!canvas) return;
    samples.fill(128);
    if (pcm) {
      const raw = atob(pcm);
      for (let index=0; index<Math.min(raw.length,samples.length); index++) {
        samples[index] = raw.charCodeAt(index);
      }
    }
    const mode = modes.find(item => item.id===canvas.dataset.effect);
    if (!mode || mode.id==="none") return;
    if (mode.renderer) {
      waveFrame(canvas,mode,pcm);
      return;
    }
    if (mode.preset!==undefined) {
      ambienceFrame(canvas,mode,pcm);
      return;
    }
    let active = painters.get(canvas);
    if (active?.id!==mode.id) {
      const Painter = mode.oscStyle ? WebampClassic.WavePaintHandler : WebampClassic.BarPaintHandler;
      const painter = new Painter({
        canvas, colors, analyser, oscStyle:mode.oscStyle || "lines",
        bandwidth:mode.bandwidth || "wide", coloring:mode.coloring || "normal", peaks:true,
        saFalloff:"moderate", saPeakFalloff:"slow", sa:mode.oscStyle ? "oscilloscope" : "analyzer",
        renderHeight:16, smallVis:false, pixelDensity:1, doubled:true, isMWOpen:true
      });
      painter.prepare();
      active={id:mode.id,painter,context:canvas.getContext("2d")};
      painters.set(canvas,active);
    }
    const {context,painter}=active;
    context.clearRect(0,0,canvas.width,canvas.height);
    if (mode.bandwidth && pcm) {
      const step=mode.bandwidth==="wide" ? 4 : canvas.width;
      const width=mode.bandwidth==="wide" ? 3 : canvas.width;
      context.fillStyle="rgba(153,243,201,.26)";
      for (let x=0;x<canvas.width;x+=step) context.fillRect(x,canvas.height-1,width,1);
    }
    painter.paintFrame();
  }

  return {modes,frame};
})();
