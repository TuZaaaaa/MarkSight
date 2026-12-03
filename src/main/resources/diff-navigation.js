const changes = document.querySelector('.changes');
let selectedLink;
let selectedTarget;

changes?.addEventListener('click', event => {
    const link = event.target.closest('a[href^="#"]');
    if (!link) return;

    const target = document.getElementById(link.hash.slice(1));
    if (!target) return;

    event.preventDefault();
    selectedLink?.removeAttribute('aria-current');
    selectedTarget?.classList.remove('current-change');
    link.setAttribute('aria-current', 'location');
    target.classList.add('current-change');
    const scrollport = target.closest('main');
    const firstMark = scrollport && target.offsetHeight > scrollport.clientHeight
        ? target.querySelector('mark')
        : null;
    (firstMark ?? target).scrollIntoView({ block: 'center', inline: 'nearest' });
    selectedLink = link;
    selectedTarget = target;
});
