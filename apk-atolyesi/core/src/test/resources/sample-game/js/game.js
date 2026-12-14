(function () {
  var canvas = document.getElementById('oyun');
  var ctx = canvas.getContext('2d');
  var skor = 0;
  var top = { x: 160, y: 240, vx: 2.5, vy: 3 };
  canvas.addEventListener('pointerdown', function () {
    skor++;
    document.getElementById('skor').textContent = 'Skor: ' + skor;
    localStorage.setItem('skor', String(skor));
  });
  function kare() {
    top.x += top.vx; top.y += top.vy;
    if (top.x < 10 || top.x > 310) top.vx *= -1;
    if (top.y < 10 || top.y > 470) top.vy *= -1;
    ctx.clearRect(0, 0, 320, 480);
    ctx.fillStyle = '#f2aa4c';
    ctx.beginPath(); ctx.arc(top.x, top.y, 10, 0, Math.PI * 2); ctx.fill();
    requestAnimationFrame(kare);
  }
  kare();
})();
