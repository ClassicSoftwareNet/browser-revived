package com.android.browser;

/**
 * Plain HTML (zero CSS) built-in test page accessible via browser:demo.
 * Lets users test standard HTML controls, dialogs, file upload, storage, media, and canvas.
 */
public final class DemoPageHelper {

    public static final String DEMO_PAGE_URL = "browser:demo";

    private DemoPageHelper() {}

    public static String buildHtml() {
        return "<!DOCTYPE html>"
                + "<html>"
                + "<head>"
                + "<meta charset=\"utf-8\">"
                + "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
                + "<title>Browser Demo Page</title>"
                + "</head>"
                + "<body>"
                + "<h1>Browser Demo Page</h1>"
                + "<p>Plain HTML test page (no CSS). Use this page to test browser features.</p>"
                + "<hr>"

                + "<h2>1. JavaScript Dialogs</h2>"
                + "<p>"
                + "<button type=\"button\" onclick=\"alert('Hello from alert()!')\">Alert</button> "
                + "<button type=\"button\" onclick=\"document.getElementById('dlgOut').textContent='confirm: '+confirm('Choose OK or Cancel')\">Confirm</button> "
                + "<button type=\"button\" onclick=\"document.getElementById('dlgOut').textContent='prompt: '+prompt('Enter something:','Browser Revived')\">Prompt</button>"
                + "</p>"
                + "<p id=\"dlgOut\">Dialog result will appear here.</p>"
                + "<hr>"

                + "<h2>2. Links &amp; Popups</h2>"
                + "<ul>"
                + "<li><a href=\"https://example.com\">Normal link (example.com)</a></li>"
                + "<li><a href=\"https://example.com\" target=\"_blank\" rel=\"noopener\">Open in new tab (target=_blank)</a></li>"
                + "<li><a href=\"browser:home\">Back to Start Page (browser:home)</a></li>"
                + "<li><button type=\"button\" onclick=\"window.open('https://example.com','_blank')\">window.open()</button></li>"
                + "</ul>"
                + "<hr>"

                + "<h2>3. Form Controls &amp; Inputs</h2>"
                + "<form onsubmit=\"event.preventDefault();document.getElementById('formOut').textContent='Form submitted! Text='+this.txt.value+', Check='+this.cb1.checked+', Select='+this.sel.value;\">"
                + "<p><label>Text: <input type=\"text\" name=\"txt\" placeholder=\"Type here\"></label></p>"
                + "<p><label>Password: <input type=\"password\" name=\"pw\" placeholder=\"Password\"></label></p>"
                + "<p><label>Email: <input type=\"email\" name=\"em\" placeholder=\"user@example.com\"></label></p>"
                + "<p><label>Number: <input type=\"number\" name=\"num\" value=\"42\"></label></p>"
                + "<p><label>Date: <input type=\"date\" name=\"dt\"></label></p>"
                + "<p><label>Time: <input type=\"time\" name=\"tm\"></label></p>"
                + "<p><label>Color: <input type=\"color\" name=\"col\" value=\"#33b5e5\"></label></p>"
                + "<p><label>Range: <input type=\"range\" name=\"rng\" min=\"0\" max=\"100\" value=\"50\" oninput=\"document.getElementById('rngVal').textContent=this.value\"></label> <span id=\"rngVal\">50</span></p>"
                + "<p>"
                + "<label><input type=\"checkbox\" name=\"cb1\" checked> Checkbox 1</label> "
                + "<label><input type=\"checkbox\" name=\"cb2\"> Checkbox 2</label>"
                + "</p>"
                + "<p>"
                + "<label><input type=\"radio\" name=\"rad\" value=\"A\" checked> Radio A</label> "
                + "<label><input type=\"radio\" name=\"rad\" value=\"B\"> Radio B</label>"
                + "</p>"
                + "<p><label>Dropdown: "
                + "<select name=\"sel\">"
                + "<option value=\"one\">Option 1</option>"
                + "<option value=\"two\">Option 2</option>"
                + "<option value=\"three\">Option 3</option>"
                + "</select></label></p>"
                + "<p><label>Textarea:<br><textarea name=\"ta\" rows=\"3\" cols=\"30\" placeholder=\"Multi-line text\"></textarea></label></p>"
                + "<p><button type=\"submit\">Submit Form</button> <button type=\"reset\">Reset</button></p>"
                + "</form>"
                + "<p id=\"formOut\">Form output will appear here.</p>"
                + "<hr>"

                + "<h2>4. File Upload</h2>"
                + "<p><label>Single file: <input type=\"file\" onchange=\"document.getElementById('fileOut').textContent=this.files.length?this.files[0].name+' ('+this.files[0].size+' bytes)':'None'\"></label></p>"
                + "<p><label>Multiple files: <input type=\"file\" multiple onchange=\"document.getElementById('fileOut').textContent=this.files.length+' file(s) selected'\"></label></p>"
                + "<p id=\"fileOut\">No file selected.</p>"
                + "<hr>"

                + "<h2>5. Details, Progress &amp; Table</h2>"
                + "<details><summary>Tap to expand details</summary><p>Hidden details content revealed.</p></details>"
                + "<p>Progress: <progress value=\"70\" max=\"100\">70%</progress></p>"
                + "<table border=\"1\">"
                + "<tr><th>Feature</th><th>Status</th></tr>"
                + "<tr><td>HTML5</td><td>Active</td></tr>"
                + "<tr><td>JavaScript</td><td id=\"jsStatus\">No</td></tr>"
                + "</table>"
                + "<hr>"

                + "<h2>6. Canvas Touch Draw</h2>"
                + "<p>Drag inside the box below to test canvas drawing and Pull-to-Refresh guard:</p>"
                + "<canvas id=\"cv\" width=\"300\" height=\"150\" style=\"border:1px solid #000\"></canvas>"
                + "<p><button type=\"button\" onclick=\"var c=document.getElementById('cv');c.getContext('2d').clearRect(0,0,c.width,c.height);\">Clear Canvas</button></p>"
                + "<hr>"

                + "<h2>7. Storage &amp; Browser Info</h2>"
                + "<p>"
                + "<button type=\"button\" onclick=\"try{localStorage.setItem('demo_ts',String(Date.now()));document.getElementById('stOut').textContent='localStorage OK: '+localStorage.getItem('demo_ts');}catch(e){document.getElementById('stOut').textContent='Error: '+e;}\">Test localStorage</button> "
                + "<button type=\"button\" onclick=\"if(navigator.geolocation){navigator.geolocation.getCurrentPosition(function(p){document.getElementById('stOut').textContent='Geo: '+p.coords.latitude+', '+p.coords.longitude;},function(e){document.getElementById('stOut').textContent='Geo error: '+e.message;});}else{document.getElementById('stOut').textContent='Geolocation unavailable';}\">Test Geolocation</button>"
                + "</p>"
                + "<p id=\"stOut\"></p>"
                + "<p><small id=\"uaOut\"></small></p>"

                + "<script>"
                + "document.getElementById('jsStatus').textContent='Yes';"
                + "document.getElementById('uaOut').textContent='User-Agent: '+navigator.userAgent;"
                + "(function(){"
                + "var c=document.getElementById('cv'),ctx=c.getContext('2d'),down=false;"
                + "function pos(e){var r=c.getBoundingClientRect();var t=e.touches?e.touches[0]:e;return {x:t.clientX-r.left,y:t.clientY-r.top};}"
                + "function start(e){down=true;var p=pos(e);ctx.beginPath();ctx.moveTo(p.x,p.y);e.preventDefault();}"
                + "function move(e){if(!down)return;var p=pos(e);ctx.lineTo(p.x,p.y);ctx.stroke();e.preventDefault();}"
                + "function end(){down=false;}"
                + "c.addEventListener('mousedown',start);c.addEventListener('mousemove',move);window.addEventListener('mouseup',end);"
                + "c.addEventListener('touchstart',start,{passive:false});c.addEventListener('touchmove',move,{passive:false});c.addEventListener('touchend',end);"
                + "})();"
                + "</script>"
                + "</body>"
                + "</html>";
    }
}
